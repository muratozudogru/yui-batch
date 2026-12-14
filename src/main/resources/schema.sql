CREATE TABLE IF NOT EXISTS imports (
 id uuid PRIMARY KEY, filename text NOT NULL, uploaded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 started_at timestamptz, finished_at timestamptz, status text NOT NULL, reason text,
 total bigint, processed bigint NOT NULL DEFAULT 0, successful bigint NOT NULL DEFAULT 0,
 invalid bigint NOT NULL DEFAULT 0, duplicates bigint NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS customers (
 record_hash text PRIMARY KEY, customer_id text NOT NULL, first_name text NOT NULL,
 last_name text NOT NULL, national_id text NOT NULL, email text NOT NULL,
 phone text NOT NULL, birth_date date NOT NULL, created_date date NOT NULL
);
CREATE TABLE IF NOT EXISTS import_errors (
 import_id uuid REFERENCES imports(id), line bigint, original_values jsonb,
 missing_fields text, invalid_fields text, other_error text, original_line text,
 PRIMARY KEY (import_id,line)
);
