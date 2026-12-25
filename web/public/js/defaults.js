// Same defaults as the Android app (domain/Domain.kt DefaultCategories).
const EXPENSE = [
  ['Food', '🍔', '#10B981'], ['Groceries', '🛒', '#22C55E'], ['Transport', '🚗', '#F59E0B'], ['Shopping', '🛍️', '#EC4899'],
  ['Bills', '🧾', '#3B82F6'], ['Rent', '🏠', '#6366F1'], ['Health', '💊', '#EF4444'], ['Entertainment', '🎬', '#8B5CF6'],
  ['Travel', '✈️', '#06B6D4'], ['Education', '📚', '#A16207'], ['Gifts', '🎁', '#F472B6'], ['Other', '📌', '#94A3B8'],
];
const INCOME = [
  ['Salary', '💼', '#22C55E'], ['Business', '🏪', '#3B82F6'], ['Rent received', '🏘️', '#8B5CF6'],
  ['Interest', '📈', '#06B6D4'], ['Gift', '🎁', '#F472B6'], ['Other income', '💰', '#94A3B8'],
];
const REMINDER = [
  ['ATM / Debit card', '💳', '#3B82F6'], ['Credit card', '💳', '#8B5CF6'], ['Driving licence', '🪪', '#F59E0B'],
  ['Passport', '🛂', '#6366F1'], ['Vehicle insurance', '🚗', '#06B6D4'], ['Vehicle PUC', '💨', '#22C55E'],
  ['Vehicle service', '🔧', '#A16207'], ['Health insurance', '🏥', '#EF4444'], ['Life insurance', '🛡️', '#10B981'],
  ['FD / RD maturity', '🏦', '#3B82F6'], ['Warranty', '🧾', '#94A3B8'], ['Subscription', '📺', '#EC4899'],
  ['Gas cylinder', '🔥', '#F59E0B'], ['Medicine refill', '💊', '#EF4444'], ['Birthday', '🎂', '#F472B6'],
  ['Anniversary', '💍', '#EC4899'], ['Other', '📌', '#94A3B8'],
];

export const PALETTE = ['#10B981', '#22C55E', '#F59E0B', '#EF4444', '#EC4899', '#8B5CF6', '#6366F1', '#3B82F6', '#06B6D4', '#A16207', '#F472B6', '#94A3B8'];

export function defaultCategories() {
  const make = (list, kind, start) => list.map(([name, emoji, color], i) => ({ name, emoji, color, kind, sortOrder: start + i }));
  return [...make(EXPENSE, 'EXPENSE', 0), ...make(INCOME, 'INCOME', 100), ...make(REMINDER, 'REMINDER', 200)];
}
