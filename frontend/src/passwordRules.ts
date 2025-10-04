export const MIN_PASSWORD_CHARS = 12;
export const MAX_PASSWORD_BYTES = 72;

export const PASSWORD_HINT = `At least ${MIN_PASSWORD_CHARS} characters and at most ${MAX_PASSWORD_BYTES} bytes in UTF-8 (accented or non Latin characters take more than one byte).`;

/** Mirrors the server policy (PasswordPolicy). The server decides. Returns a message or null. */
export function checkPassword(password: string, username?: string): string | null {
  if (!password.trim()) return 'Password must not be blank.';
  if ([...password].length < MIN_PASSWORD_CHARS) return `Password must have at least ${MIN_PASSWORD_CHARS} characters.`;
  if (new TextEncoder().encode(password).length > MAX_PASSWORD_BYTES) return `Password must be at most ${MAX_PASSWORD_BYTES} bytes (UTF-8).`;
  if (username && password.trim().toLowerCase() === username.trim().toLowerCase()) return 'Password must not equal the username.';
  return null;
}
