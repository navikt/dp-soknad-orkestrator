-- fagsakId kan være et Arena-saksnummer (heltall) eller en sak-ID fra dp-sak (UUID).
ALTER TABLE soknad
    ALTER COLUMN fagsak_id TYPE TEXT USING fagsak_id::text;
