-- The track of the set chosen when a film's script is stored; empty for a film without music.
ALTER TABLE film ADD COLUMN music_track VARCHAR(64);
