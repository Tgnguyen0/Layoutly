ALTER TABLE projects DROP CONSTRAINT IF EXISTS projects_framework;
ALTER TABLE projects ALTER COLUMN framework TYPE varchar(16);
ALTER TABLE projects ADD CONSTRAINT projects_framework CHECK (framework IN ('HTML','REACT','REACT_NATIVE'));
ALTER TABLE exports ALTER COLUMN format TYPE varchar(16);
