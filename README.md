# SoulChat

Private, end-to-end encrypted messenger for Android. No phone number, no address book upload, no ads.

- Account: a 12-word phrase makes an Ed25519 identity and an X25519 agreement key on the phone.
- Messages: each one is sealed on the sending phone with a fresh key (X25519 + HKDF-SHA256 +
  ChaCha20-Poly1305) and can only be opened on the receiving phone. The relay carries ciphertext.
- Storage: local, sealed with a key in the Android keystore. Media files are sealed the same way.
- Relay: a Cloudflare Worker with one Durable Object per user. It authenticates a phone by a signature
  over a challenge, holds undelivered envelopes for at most 30 days and deletes them on fetch.
- Two flavours from one source: `normal` (what friends install) and `owner` (Ahmed's own build, with
  his credit and the relay controls). The owner build has no way to read anyone's messages: keys never
  leave the phones, and the relay only ever holds sealed envelopes.

Build: `./gradlew assembleNormalRelease assembleOwnerRelease` (JDK 17, Android SDK 34).

Relay: `cd relay && npx wrangler deploy` (free plan, Durable Objects with SQLite storage).
