ALTER TABLE soknad
    ADD COLUMN kilde TEXT NOT NULL DEFAULT 'DIGITAL';
ALTER TABLE soknad
    ADD COLUMN opprettet_av TEXT NULL;
ALTER TABLE soknad
    ADD COLUMN mottatt_dato DATE NULL;
-- Fagsaken papirsøknaden hører til. Bare satt for manuelt registrerte søknader.
ALTER TABLE soknad
    ADD COLUMN fagsak_id BIGINT NULL;

-- En journalpost kan bare være koblet til én aktiv manuelt registrert søknad.
-- Gjelder bare manuelle søknader, slik at eksisterende data ikke påvirkes.
CREATE UNIQUE INDEX IF NOT EXISTS soknad_manuell_journalpost_id_unik
    ON soknad (journalpost_id)
    WHERE kilde = 'MANUELL' AND tilstand <> 'SLETTET_AV_SYSTEM';
