UPDATE capability_catalog
SET enabled = true
WHERE capability = 'image.inspect' AND enabled = false;
