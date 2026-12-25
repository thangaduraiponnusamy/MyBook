package com.mybook.app.data

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseOptions
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.mybook.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.cancellation.CancellationException

/** Firebase connection. Values come from BuildConfig (GitHub variables at build time), no google-services.json. */
class Cloud(val app: FirebaseApp, val auth: FirebaseAuth, val db: FirebaseFirestore) {
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Errors of writes that finished after the screen moved on (e.g. synced later, then rejected). */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    fun report(e: Exception) {
        Log.w("MyBook", "Cloud error", e)
        _errors.tryEmit(friendlyError(e).message ?: "Something went wrong")
    }

    companion object {
        val configured: Boolean get() = BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()

        fun create(context: Context): Cloud? {
            if (!configured) return null
            val existing = FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            val app = existing ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .build(),
            )
            val auth = FirebaseAuth.getInstance(app)
            val db = FirebaseFirestore.getInstance(app)
            if (existing == null) useEmulators(auth, db)
            return Cloud(app, auth, db)
        }

        /** Debug/test builds only (FIREBASE_EMULATOR_HOST is always empty in release). */
        fun useEmulators(auth: FirebaseAuth, db: FirebaseFirestore) {
            val host = BuildConfig.FIREBASE_EMULATOR_HOST
            if (host.isBlank()) return
            auth.useEmulator(host, 9099)
            db.useEmulator(host, 8080)
        }
    }
}

/** User-friendly messages, same wording as the web app. */
fun friendlyError(e: Throwable): Exception {
    val text = when {
        e is FirebaseAuthInvalidCredentialsException || e is FirebaseAuthInvalidUserException -> "Wrong login or password"
        e is FirebaseTooManyRequestsException -> "Too many attempts. Try again later."
        e is FirebaseAuthUserCollisionException -> "An account with this login already exists"
        e is FirebaseAuthWeakPasswordException -> "Password is too weak"
        e is FirebaseNetworkException -> "No internet connection"
        e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED -> "You do not have permission for this"
        e is FirebaseFirestoreException && e.code == FirebaseFirestoreException.Code.UNAVAILABLE -> "No internet connection"
        else -> return (e as? Exception) ?: Exception(e.message ?: e.javaClass.simpleName)
    }
    return IllegalStateException(text, e)
}

data class Profile(val name: String, val mustChangePassword: Boolean, val disabled: Boolean)

sealed interface Session {
    data object NotConfigured : Session
    data object Loading : Session
    data class SignedOut(val message: String? = null) : Session
    data class Ready(val user: FirebaseUser, val profile: Profile) : Session {
        val uid: String get() = user.uid
        val master: Boolean get() = user.email == Login.MASTER_EMAIL
    }
}

/** Sign-in state and account actions (login with email, mobile number or admin2). */
class AuthManager(private val context: Context, private val cloud: Cloud?, private val scope: CoroutineScope) {
    private val _session = MutableStateFlow<Session>(if (cloud == null) Session.NotConfigured else Session.Loading)
    val session: StateFlow<Session> = _session.asStateFlow()

    val ready: Session.Ready? get() = _session.value as? Session.Ready

    // Bumped on every sign-in/out; a profile load that finishes after a newer change is ignored.
    private val authChanges = AtomicInteger()

    init {
        cloud?.auth?.addAuthStateListener { auth ->
            val change = authChanges.incrementAndGet()
            val user = auth.currentUser
            if (user == null) {
                if (_session.value !is Session.SignedOut) _session.value = Session.SignedOut()
            } else if ((_session.value as? Session.Ready)?.uid != user.uid) {
                scope.launch { load(user, change) }
            }
        }
    }

    private suspend fun load(user: FirebaseUser, change: Int) {
        _session.value = Session.Loading
        try {
            val profile = ensureProfile(user)
            if (change != authChanges.get()) return
            if (profile.disabled) {
                cloud!!.auth.signOut()
                _session.value = Session.SignedOut("This account is disabled. Ask the master (admin2).")
            } else {
                _session.value = Session.Ready(user, profile)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("MyBook", "Profile load failed", e)
            if (change != authChanges.get()) return
            cloud!!.auth.signOut()
            _session.value = Session.SignedOut(friendlyError(e).message)
        }
    }

    /** Returns users/{uid}; creates it (and the login lookup) on first sign-in, like the web app. */
    private suspend fun ensureProfile(user: FirebaseUser): Profile {
        val db = cloud!!.db
        val email = user.email.orEmpty()
        val ref = db.collection("users").document(user.uid)
        val snap = ref.get().await()
        if (snap.exists()) return snap.toProfile()
        val name = if (email == Login.MASTER_EMAIL) "Master" else Login.display(email)
        try {
            ref.set(
                mapOf(
                    "login" to email,
                    "name" to name,
                    "mustChangePassword" to true,
                    "disabled" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
        } catch (e: FirebaseFirestoreException) {
            // Another load of the same login created it first (a second create counts as a denied update).
            val now = ref.get(Source.SERVER).await()
            if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED || !now.exists()) throw e
            return now.toProfile()
        }
        val loginRef = db.collection("logins").document(email)
        try {
            if (!loginRef.get().await().exists()) loginRef.set(mapOf("uid" to user.uid, "name" to name)).await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED || !loginRef.get(Source.SERVER).await().exists()) throw e
        }
        return Profile(name, mustChangePassword = true, disabled = false)
    }

    private fun DocumentSnapshot.toProfile() = Profile(
        name = getString("name").orEmpty(),
        mustChangePassword = getBoolean("mustChangePassword") == true,
        disabled = getBoolean("disabled") == true,
    )

    suspend fun signIn(login: String, password: String) {
        val email = Login.toEmail(login)
        require(password.isNotEmpty()) { "Enter your password" }
        try {
            cloud!!.auth.signInWithEmailAndPassword(email, password).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw friendlyError(e)
        }
    }

    fun signOut() {
        cloud?.auth?.signOut()
    }

    suspend fun changePassword(current: String, next: String) {
        require(next.length >= 8) { "New password needs at least 8 characters" }
        require(next != current) { "Choose a different password" }
        val session = ready ?: error("Please sign in again")
        try {
            val user = session.user
            user.reauthenticate(EmailAuthProvider.getCredential(user.email.orEmpty(), current)).await()
            user.updatePassword(next).await()
            cloud!!.db.collection("users").document(user.uid).update("mustChangePassword", false).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw friendlyError(e)
        }
        _session.value = session.copy(profile = session.profile.copy(mustChangePassword = false))
    }

    /** login email -> (uid, name) of an existing account, or null. */
    suspend fun findLogin(login: String): Pair<String, String>? {
        val email = Login.toEmail(login)
        val snap = cloud!!.db.collection("logins").document(email).get().await()
        if (!snap.exists()) return null
        return snap.getString("uid").orEmpty() to snap.getString("name").orEmpty()
    }

    /**
     * Creates an account without signing the current user out (separate Firebase app instance, like the web app).
     * The new user must change [tempPassword] at first login. Returns the new uid.
     */
    suspend fun createAccount(login: String, name: String, tempPassword: String): String {
        val email = Login.toEmail(login)
        require(email != Login.MASTER_EMAIL) { "This login is reserved" }
        require(tempPassword.length >= 8) { "Temporary password needs at least 8 characters" }
        val primary = cloud!!.app
        val second = FirebaseApp.initializeApp(context, primary.options, "create-${System.currentTimeMillis()}")
        try {
            val auth = FirebaseAuth.getInstance(second)
            val db = FirebaseFirestore.getInstance(second)
            Cloud.useEmulators(auth, db)
            val user = auth.createUserWithEmailAndPassword(email, tempPassword).await().user ?: error("Account not created")
            val cleanName = name.trim().take(60).ifEmpty { Login.display(email) }
            db.collection("users").document(user.uid).set(
                mapOf(
                    "login" to email,
                    "name" to cleanName,
                    "mustChangePassword" to true,
                    "disabled" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            db.collection("logins").document(email).set(mapOf("uid" to user.uid, "name" to cleanName)).await()
            auth.signOut()
            db.terminate().await()
            return user.uid
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw friendlyError(e)
        } finally {
            second.delete()
        }
    }
}
