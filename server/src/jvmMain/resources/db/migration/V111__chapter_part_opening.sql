-- Whether the chapter that opens a part is shown as the part's header (MERGED) or as a chapter of its own (SEPARATE),
-- as chosen by hand. AUTOMATIC means nobody chose and the names of the two decide. Always AUTOMATIC on a chapter
-- without a part_title: every write of chapters goes through the rule that keeps that true.
ALTER TABLE book_chapters ADD COLUMN part_opening TEXT NOT NULL DEFAULT 'AUTOMATIC';
