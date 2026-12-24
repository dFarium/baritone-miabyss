CREATE TABLE projects (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text NOT NULL,
    status text NOT NULL CHECK (status IN ('created','running','paused','stopped','completed')),
    min_x int NOT NULL, min_y int NOT NULL, min_z int NOT NULL,
    max_x int NOT NULL, max_y int NOT NULL, max_z int NOT NULL,
    layer_height int NOT NULL CHECK (layer_height > 0),
    sector_size int NOT NULL CHECK (sector_size > 0),
    revision int NOT NULL DEFAULT 1,
    quota_reached_at timestamptz,
    created_at timestamptz NOT NULL,
    CHECK (min_x <= max_x AND min_y <= max_y AND min_z <= max_z)
);
-- Un worker solo puede recibir trabajo de un proyecto: nunca hay dos en marcha.
CREATE UNIQUE INDEX projects_one_active ON projects ((true)) WHERE status IN ('running','paused');

CREATE TABLE layers (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id bigint NOT NULL REFERENCES projects,
    number int NOT NULL,
    min_y int NOT NULL,
    max_y int NOT NULL,
    status text NOT NULL CHECK (status IN ('locked','mining','verifying','verified')),
    UNIQUE (project_id, number)
);

CREATE TABLE sectors (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    layer_id bigint NOT NULL REFERENCES layers,
    ix int NOT NULL, iz int NOT NULL,
    min_x int NOT NULL, min_z int NOT NULL,
    max_x int NOT NULL, max_z int NOT NULL,
    status text NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','mining','mined','verifying','verified')),
    generation int NOT NULL DEFAULT 0,
    rework_count int NOT NULL DEFAULT 0,
    blocks_cleared int NOT NULL DEFAULT 0,
    -- Un vecino se volvió a excavar: el repaso en curso o pendiente de confirmar ya no basta.
    recheck boolean NOT NULL DEFAULT false,
    UNIQUE (layer_id, ix, iz)
);

CREATE TABLE workers (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text NOT NULL UNIQUE,
    token_hash bytea NOT NULL UNIQUE,
    state text NOT NULL DEFAULT 'IDLE',
    state_session bigint,
    state_seq bigint NOT NULL DEFAULT 0,
    -- Dónde quedó: piso (su id, que no se repite entre proyectos) y sector del último que recibió.
    last_layer bigint,
    last_ix int,
    last_iz int,
    last_seen_at timestamptz,
    progress_saved_at timestamptz,
    created_at timestamptz NOT NULL
);

CREATE TABLE worker_sessions (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    worker_id bigint NOT NULL REFERENCES workers,
    connected_at timestamptz NOT NULL,
    disconnected_at timestamptz
);

CREATE TABLE assignments (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sector_id bigint NOT NULL REFERENCES sectors,
    worker_id bigint NOT NULL REFERENCES workers,
    generation int NOT NULL,
    kind text NOT NULL CHECK (kind IN ('mine','verify')),
    lease_expires_at timestamptz NOT NULL,
    acknowledged_at timestamptz,
    blocks_cleared int NOT NULL DEFAULT 0,
    created_at timestamptz NOT NULL,
    ended_at timestamptz,
    end_reason text CHECK (end_reason IN ('completed','stopped','expired')),
    UNIQUE (sector_id, generation)
);
CREATE UNIQUE INDEX assignments_active_sector ON assignments (sector_id) WHERE ended_at IS NULL;
CREATE UNIQUE INDEX assignments_active_worker ON assignments (worker_id) WHERE ended_at IS NULL;

CREATE TABLE commands (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id bigint NOT NULL REFERENCES projects,
    worker_id bigint NOT NULL REFERENCES workers,
    kind text NOT NULL CHECK (kind IN ('pause','resume','stop')),
    created_at timestamptz NOT NULL,
    sent_at timestamptz NOT NULL,
    acknowledged_at timestamptz,
    superseded_at timestamptz
);

CREATE TABLE events (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id bigint REFERENCES projects,
    worker_id bigint REFERENCES workers,
    sector_id bigint REFERENCES sectors,
    kind text NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE TABLE deposits (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id bigint NOT NULL REFERENCES projects,
    worker_id bigint NOT NULL REFERENCES workers,
    message_id text NOT NULL,
    item text NOT NULL,
    count int NOT NULL CHECK (count > 0),
    is_stone boolean NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE TABLE storage_locations (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id bigint NOT NULL REFERENCES projects,
    category text NOT NULL CHECK (category IN ('stone','valuables','potions','food','tools')),
    chest_x int NOT NULL, chest_y int NOT NULL, chest_z int NOT NULL,
    stand_x int NOT NULL, stand_y int NOT NULL, stand_z int NOT NULL
);

CREATE TABLE metric_samples (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    worker_id bigint NOT NULL REFERENCES workers,
    assignment_id bigint NOT NULL REFERENCES assignments,
    blocks_cleared int NOT NULL,
    sampled_at timestamptz NOT NULL
);

CREATE TABLE configuration_revisions (
    project_id bigint NOT NULL REFERENCES projects,
    revision int NOT NULL,
    active_workers int NOT NULL CHECK (active_workers > 0),
    max_blocks_per_second double precision NOT NULL CHECK (max_blocks_per_second > 0 AND max_blocks_per_second <= 20),
    stone_quota int NOT NULL CHECK (stone_quota > 0),
    created_at timestamptz NOT NULL,
    PRIMARY KEY (project_id, revision)
);

CREATE TABLE inbox (
    worker_id bigint NOT NULL REFERENCES workers,
    message_id text NOT NULL,
    status text NOT NULL CHECK (status IN ('ok','rejected')),
    reason text,
    received_at timestamptz NOT NULL,
    PRIMARY KEY (worker_id, message_id)
);
CREATE INDEX inbox_received ON inbox (received_at);
