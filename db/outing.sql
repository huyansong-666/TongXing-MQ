CREATE TABLE IF NOT EXISTS outing (
    id CHAR(36) PRIMARY KEY,
    host_id BIGINT NOT NULL,
    title VARCHAR(80) NOT NULL,
    place VARCHAR(160) NOT NULL,
    details VARCHAR(1200) NOT NULL,
    opens_at BIGINT NOT NULL,
    starts_at BIGINT NOT NULL,
    capacity INT NOT NULL,
    available INT NOT NULL,
    CHECK (available BETWEEN 0 AND capacity),
    CHECK (capacity BETWEEN 1 AND 10000),
    CHECK (opens_at < starts_at)
);
CREATE TABLE IF NOT EXISTS outing_signup (
    outing_id CHAR(36) NOT NULL,
    user_id BIGINT NOT NULL,
    ticket CHAR(36) NOT NULL UNIQUE,
    state VARCHAR(16) NOT NULL,
    deadline BIGINT NOT NULL,
    PRIMARY KEY (outing_id,user_id),
    FOREIGN KEY (outing_id) REFERENCES outing(id)
);
CREATE INDEX ix_signup_due ON outing_signup(state,deadline);
CREATE INDEX ix_outing_start ON outing(starts_at);
