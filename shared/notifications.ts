export const reminderMinutes = [0, 30, 60, 90, 120, 150, 180, 210, 240, 300, 360]
export type Preferences = { updates: boolean, feed: number, diaper: number }
export type PushSettings = { publicKey: string, preferences: Preferences | null }
