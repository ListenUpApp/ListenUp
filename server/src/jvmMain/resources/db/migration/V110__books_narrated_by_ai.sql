-- Whether AI reads the book instead of people. A flagged book has no narrator credit; BookAggregateWriter keeps
-- that true for every write. Existing rows start at 0, those credited to a contributor called "Virtual Voice"
-- included: only somebody asking for it turns those into AI-narrated books.
ALTER TABLE books ADD COLUMN narrated_by_ai INTEGER NOT NULL DEFAULT 0;
