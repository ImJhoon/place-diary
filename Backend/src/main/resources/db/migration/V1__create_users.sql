CREATE TABLE users (
    id uuid PRIMARY KEY,
    email text NOT NULL,
    auth_type text NOT NULL,
    password_hash text,
    provider text,
    provider_user_id text,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT users_email_unique UNIQUE (email),
    CONSTRAINT users_provider_identity_unique UNIQUE (provider, provider_user_id),
    CONSTRAINT users_email_normalized CHECK (
        email <> '' AND email = lower(email) AND email !~ '^[[:space:]]|[[:space:]]$'
    ),
    CONSTRAINT users_auth_fields_check CHECK (
        (auth_type = 'local' AND password_hash IS NOT NULL
            AND provider IS NULL AND provider_user_id IS NULL)
        OR
        (auth_type = 'social' AND password_hash IS NULL
            AND provider IS NOT NULL AND provider_user_id IS NOT NULL)
    )
);
