-- An export file is written under a temp name, the database commit comes first, and only then is the file renamed
-- to its final name. published = false means the batch is committed but its file still has the temp name.
ALTER TABLE export_batch ADD COLUMN published BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE export_batch ADD COLUMN temp_file_name VARCHAR(255);
