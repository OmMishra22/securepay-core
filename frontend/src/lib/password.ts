const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789';

/** Random temporary password from a cryptographic source; the person must replace it at first sign-in. */
export function generateTemporaryPassword(length = 16): string {
  const bytes = new Uint8Array(length);
  globalThis.crypto.getRandomValues(bytes);
  // Reject bytes outside the largest multiple of the alphabet size so every character is equally likely.
  const limit = 256 - (256 % ALPHABET.length);
  let out = '';
  for (const b of bytes) if (b < limit) out += ALPHABET[b % ALPHABET.length];
  return out.length >= length ? out.slice(0, length) : out + generateTemporaryPassword(length - out.length);
}
