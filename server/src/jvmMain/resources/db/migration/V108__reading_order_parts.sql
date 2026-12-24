-- Part of a book as an entry in a reading order (#1728): a run of whole chapters, such as one story from a collection.
-- A table of its own, not columns on reading_order_books: apps that don't know parts pull that list whole, and would
-- show the book once for every part. The two tables share one sequence of positions.
CREATE TABLE reading_order_parts (
    id               TEXT    NOT NULL PRIMARY KEY,  -- client-minted entry id, never the same as a whole book's
    reading_order_id TEXT    NOT NULL REFERENCES reading_orders(id) ON DELETE CASCADE,
    book_id          TEXT    NOT NULL,
    position         INTEGER NOT NULL,
    name             TEXT    NOT NULL,
    -- Both ends as the book has them now. Chapter ids don't survive a rescan, so an end is known by its place in the
    -- book (from 1), its name and its start.
    first_number     INTEGER NOT NULL,
    first_title      TEXT    NOT NULL,
    first_start_ms   INTEGER NOT NULL,
    last_number      INTEGER NOT NULL,
    last_title       TEXT    NOT NULL,
    last_start_ms    INTEGER NOT NULL,
    end_ms           INTEGER NOT NULL,              -- where the last chapter ends
    chapters_lost    INTEGER NOT NULL DEFAULT 0,    -- 1 when a rescan couldn't find both ends; the times stay as they were
    created_at       INTEGER NOT NULL,
    updated_at       INTEGER NOT NULL,
    revision         INTEGER NOT NULL,
    deleted_at       INTEGER,
    client_op_id     TEXT
);
CREATE INDEX idx_reading_order_parts_book ON reading_order_parts(book_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_reading_order_parts_revision ON reading_order_parts(revision);
CREATE INDEX idx_reading_order_parts_order ON reading_order_parts(reading_order_id);

-- What someone said by hand about one part. User-scoped. `id` is the deterministic "<user_id>:<entry_id>", computable
-- on both sides. A removed part keeps its marks: they count again when it is put back.
CREATE TABLE reading_order_part_marks (
    id               TEXT    NOT NULL PRIMARY KEY,
    user_id          TEXT    NOT NULL,
    entry_id         TEXT    NOT NULL,
    finished_at      INTEGER,                       -- when they marked it as finished
    counts_from      INTEGER,                       -- only listening from here on counts
    created_at       INTEGER NOT NULL,
    updated_at       INTEGER NOT NULL,
    revision         INTEGER NOT NULL,
    deleted_at       INTEGER,
    client_op_id     TEXT
);
CREATE UNIQUE INDEX idx_reading_order_part_marks_user_entry ON reading_order_part_marks(user_id, entry_id);
CREATE INDEX idx_reading_order_part_marks_entry ON reading_order_part_marks(entry_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_reading_order_part_marks_revision ON reading_order_part_marks(revision);

-- The part a place was reached in, or NULL when the book itself was played; every write replaces it.
ALTER TABLE playback_positions ADD COLUMN reading_order_entry_id TEXT;
-- Only listening from here on counts for the book's parts, epoch ms; discarding progress sets it. It only ever rises.
ALTER TABLE playback_positions ADD COLUMN listening_counts_from INTEGER;
-- When the reader last answered whether finishing its parts finishes the book, epoch ms. It only ever rises.
ALTER TABLE playback_positions ADD COLUMN parts_question_at INTEGER;
-- When the reader acted to finish the book, epoch ms: not finished_at, the day they gave it, and not last_played_at,
-- which later saves of the finished book move on. NULL while unfinished, and for books finished before this. Server only.
ALTER TABLE playback_positions ADD COLUMN finish_recorded_at INTEGER;
-- The time the app sent for that finish, before a clock that runs ahead was cut to this server's, epoch ms. It tells the
-- same finish sent again from a new one. Server only.
ALTER TABLE playback_positions ADD COLUMN finish_sent_at INTEGER;
