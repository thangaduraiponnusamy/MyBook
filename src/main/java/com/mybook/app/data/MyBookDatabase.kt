package com.mybook.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mybook.app.domain.DefaultCategories
import java.time.LocalDate

class Converters {
    @TypeConverter
    fun fromDate(value: LocalDate?): Long? = value?.toEpochDay()

    @TypeConverter
    fun toDate(value: Long?): LocalDate? = value?.let(LocalDate::ofEpochDay)

    @TypeConverter
    fun fromList(value: List<String>): String = value.joinToString("\n")

    @TypeConverter
    fun toList(value: String): List<String> = if (value.isEmpty()) emptyList() else value.split("\n")
}

@Database(
    entities = [
        BookEntity::class,
        MemberEntity::class,
        CategoryEntity::class,
        ExpenseEntity::class,
        ReminderEntity::class,
    ],
    version = 6,
    exportSchema = false,
)
@TypeConverters(Converters::class)
abstract class MyBookDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun memberDao(): MemberDao
    abstract fun categoryDao(): CategoryDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun reminderDao(): ReminderDao

    companion object {
        // v3 briefly added an SMS import table; v4 removes it again.
        private val MIGRATION_2_4 = object : Migration(2, 4) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `sms_imports`")
            }
        }

        // v5: renewal / expiry reminders (remind days before, note) and default reminder types.
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `remindDaysBefore` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `reminders` ADD COLUMN `note` TEXT NOT NULL DEFAULT ''")
                DefaultCategories.reminderTypes().forEach {
                    db.execSQL(
                        "INSERT INTO `categories` (`id`, `name`, `emoji`, `color`, `kind`, `sortOrder`) VALUES (?, ?, ?, ?, ?, ?)",
                        arrayOf<Any>(it.id, it.name, it.emoji, it.color, it.kind.name, it.sortOrder),
                    )
                }
            }
        }

        // v6: data lives in Firebase; the local database is only kept to upload old phone data once.
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `createdBy` TEXT NOT NULL DEFAULT ''")
            }
        }

        // POC: schema changes without a migration reset local data.
        fun create(context: Context): MyBookDatabase =
            Room.databaseBuilder(context, MyBookDatabase::class.java, "mybook.db")
                .addMigrations(MIGRATION_2_4, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .fallbackToDestructiveMigration()
                .build()
    }
}
