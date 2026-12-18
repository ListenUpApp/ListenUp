-- reading_order_books is keyed by its entry id, not by (reading_order_id, book_id).
--
-- An entry is a book's place in a reading order, and it is its own thing: its opaque `id` is the identity
-- clients address it by when they remove or reorder it, so the same book may later hold more than one
-- entry in an order (segments). A second whole-book entry is refused by the add rule, not by the key.
--
-- SQLite can't drop a primary key, so the table is rebuilt. The old table is renamed ASIDE and the new one
-- created under the real name, for the reason V62 gives: renaming a `_new` table onto the real name leaves
-- the name quoted in sqlite_master. Its indexes go with the old table, so they are created again after it
-- is dropped; the unique index on `id` is now the primary key. The order index covers removed entries too,
-- so the ON DELETE CASCADE from reading_orders can use it as well as the live-entry reads.

ALTER TABLE reading_order_books RENAME TO reading_order_books_old;

CREATE TABLE reading_order_books (
    id               TEXT    NOT NULL PRIMARY KEY,
    reading_order_id TEXT    NOT NULL REFERENCES reading_orders(id) ON DELETE CASCADE,
    book_id          TEXT    NOT NULL,
    position         INTEGER NOT NULL,
    created_at       INTEGER NOT NULL,
    updated_at       INTEGER NOT NULL,
    revision         INTEGER NOT NULL,
    deleted_at       INTEGER,
    client_op_id     TEXT
);

INSERT INTO reading_order_books (
    id, reading_order_id, book_id, position, created_at, updated_at, revision, deleted_at, client_op_id
)
SELECT id, reading_order_id, book_id, position, created_at, updated_at, revision, deleted_at, client_op_id
FROM reading_order_books_old;

DROP TABLE reading_order_books_old;

CREATE INDEX idx_reading_order_books_book ON reading_order_books(book_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_reading_order_books_revision ON reading_order_books(revision);
CREATE INDEX idx_reading_order_books_order ON reading_order_books(reading_order_id);
