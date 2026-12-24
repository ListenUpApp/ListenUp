-- What is kept of a person's PIN (#863), so their devices can check it offline. Never the PIN: verifier is the SHA-256 of the
-- key a device derives from the PIN with salt and iterations. Not synced; only its owner's sessions can read it.
--
-- The FK lives here only: SQLDelight can't resolve cross-.sq references, so the .sq file omits it.

CREATE TABLE profile_pins (
    user_id    TEXT    NOT NULL PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    salt       TEXT    NOT NULL,
    iterations INTEGER NOT NULL,
    verifier   TEXT    NOT NULL,
    updated_at INTEGER NOT NULL
);
