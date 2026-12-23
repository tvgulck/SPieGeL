-- Example seed for the feature 088 Ontop verification suite and the optional compose service.
-- Two countries, a three-level SKOS hierarchy and a slow view whose rows take 2 s each
-- (pg_sleep), so the suite can verify that the data source's timeout stops a slow query.
CREATE TABLE countries (code VARCHAR(10) PRIMARY KEY, name VARCHAR(100), population INT);
INSERT INTO countries (code, name, population) VALUES
  ('BE', 'Belgie', 11700000),
  ('NL', 'Nederland', 17800000);

CREATE TABLE concepts (code VARCHAR(10) PRIMARY KEY, preflabel VARCHAR(100), broader VARCHAR(10));
INSERT INTO concepts (code, preflabel, broader) VALUES
  ('TOP', 'Topconcept', NULL),
  ('MID', 'Middenconcept', 'TOP'),
  ('LEAF', 'Bladconcept', 'MID');

CREATE VIEW slow_countries AS
  SELECT code, name, population, (pg_sleep(2) IS NOT NULL) AS slept FROM countries;
