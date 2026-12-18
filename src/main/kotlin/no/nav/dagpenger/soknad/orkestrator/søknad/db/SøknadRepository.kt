package no.nav.dagpenger.soknad.orkestrator.søknad.db

import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.quizOpplysning.db.QuizOpplysningRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.Kilde
import no.nav.dagpenger.soknad.orkestrator.søknad.Søknad
import no.nav.dagpenger.soknad.orkestrator.søknad.SøknadForIdent
import no.nav.dagpenger.soknad.orkestrator.søknad.Tilstand
import no.nav.dagpenger.soknad.orkestrator.søknad.Tilstand.INNSENDT
import no.nav.dagpenger.soknad.orkestrator.søknad.Tilstand.JOURNALFØRT
import no.nav.dagpenger.soknad.orkestrator.søknad.Tilstand.PÅBEGYNT
import no.nav.dagpenger.soknad.orkestrator.søknad.Tilstand.SLETTET_AV_SYSTEM
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadTabell.journalpostId
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadTabell.tilstand
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonV2Tabell
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.exposedLogger
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.core.stringLiteral
import org.jetbrains.exposed.v1.javatime.date
import org.jetbrains.exposed.v1.javatime.dateTimeLiteral
import org.jetbrains.exposed.v1.javatime.datetime
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import org.jetbrains.exposed.v1.json.jsonb
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalDateTime.now
import java.util.UUID
import javax.sql.DataSource

class SøknadRepository(
    dataSource: DataSource,
    private val quizOpplysningRepository: QuizOpplysningRepository,
) {
    val database = Database.connect(dataSource)

    fun lagreQuizSøknad(søknad: Søknad) {
        transaction {
            // Hvis søknadId allerede finnes oppdaterer vi bare tilstand for søknaden
            SøknadTabell.upsert(
                SøknadTabell.søknadId,
                onUpdate = { it[tilstand] = stringLiteral(søknad.tilstand.name) },
            ) {
                it[søknadId] = søknad.søknadId
                it[ident] = søknad.ident
                it[tilstand] = søknad.tilstand.name
            }

            quizOpplysningRepository.lagreBarnSøknadMapping(søknadId = søknad.søknadId)

            søknad.opplysninger.forEach { quizOpplysningRepository.lagre(it) }
        }
    }

    fun opprett(søknad: Søknad): UUID =
        transaction {
            SøknadTabell.insert {
                it[søknadId] = søknad.søknadId
                it[ident] = søknad.ident
                it[tilstand] = søknad.tilstand.name
                it[kilde] = søknad.kilde.name
                it[opprettetAv] = søknad.opprettetAv
                it[mottattDato] = søknad.mottattDato
                it[fagsakId] = søknad.fagsakId
                søknad.journalpostId?.let { journalpostId -> it[SøknadTabell.journalpostId] = journalpostId }
            }[SøknadTabell.søknadId]
        }

    fun hentKilde(søknadId: UUID): Kilde? =
        transaction {
            SøknadTabell
                .select(SøknadTabell.kilde)
                .where { SøknadTabell.søknadId eq søknadId }
                .map { Kilde.valueOf(it[SøknadTabell.kilde]) }
                .firstOrNull()
        }

    /**
     * Henter søknaden som journalposten er koblet til, uansett kilde, eller null hvis den ikke er koblet til noen.
     * Søknader som er slettet av systemet teller ikke, slik at papirsøknaden kan registreres på nytt.
     * Er journalposten koblet til flere søknader, foretrekkes den manuelle. Unik indeks sørger for at det finnes
     * maks én aktiv manuell søknad per journalpost.
     */
    fun hentSøknadKobletTilJournalpost(journalpostId: String): SøknadKobletTilJournalpost? =
        transaction {
            val søknader =
                SøknadTabell
                    .select(SøknadTabell.søknadId, SøknadTabell.kilde)
                    .where { SøknadTabell.journalpostId eq journalpostId }
                    .andWhere { tilstand neq SLETTET_AV_SYSTEM.name }
                    .map {
                        SøknadKobletTilJournalpost(
                            søknadId = it[SøknadTabell.søknadId],
                            kilde = Kilde.valueOf(it[SøknadTabell.kilde]),
                        )
                    }
            søknader.firstOrNull { it.kilde == Kilde.MANUELL } ?: søknader.firstOrNull()
        }

    /**
     * Henter påbegynte manuelt registrerte søknader som saksbehandleren med [navIdent] har opprettet, nyeste først.
     * Opplysninger fra quiz hentes ikke, siden manuelle søknader ikke har det.
     */
    fun hentPåbegynteManuelleSøknaderOpprettetAv(navIdent: String): List<Søknad> =
        transaction {
            SøknadTabell
                .selectAll()
                .where { SøknadTabell.opprettetAv eq navIdent }
                .andWhere { SøknadTabell.kilde eq Kilde.MANUELL.name }
                .andWhere { tilstand eq PÅBEGYNT.name }
                // Sorterer på id (løpenummer) i stedet for opprettet. Exposed-defaulten for opprettet er now() regnet ut
                // én gang ved oppstart, så den skiller ikke søknader opprettet i samme kjøring.
                .orderBy(SøknadTabell.id, SortOrder.DESC)
                .map { mapToSøknad(it, medOpplysninger = false) }
        }

    /**
     * Markerer en manuelt registrert søknad som journalført uten PDF og journalføring.
     * Papirsøknaden er allerede journalført, så journalpostId er kjent fra opprettelsen.
     * Returnerer false hvis søknaden ikke er en påbegynt manuell søknad, for eksempel ved dobbel innsending.
     */
    fun markerManuellSøknadSomJournalført(
        søknadId: UUID,
        journalpostId: String,
        innsendtTidspunkt: LocalDateTime,
    ): Boolean =
        transaction {
            SøknadTabell.update({
                (SøknadTabell.søknadId eq søknadId) and
                    (SøknadTabell.kilde eq Kilde.MANUELL.name) and
                    (tilstand eq PÅBEGYNT.name)
            }) {
                it[SøknadTabell.journalpostId] = journalpostId
                it[SøknadTabell.innsendtTidspunkt] = innsendtTidspunkt
                it[tilstand] = JOURNALFØRT.name
            } == 1
        }

    fun hent(søknadId: UUID): Søknad? =
        transaction {
            SøknadTabell
                .selectAll()
                .where { SøknadTabell.søknadId eq søknadId }
                .map { mapToSøknad(it) }
                .firstOrNull()
        }

    fun hentPåbegynt(ident: String): Søknad? =
        transaction {
            SøknadTabell
                .selectAll()
                .where { SøknadTabell.ident eq ident }
                .andWhere { tilstand eq PÅBEGYNT.name }
                .map {
                    Søknad(
                        søknadId = it[SøknadTabell.søknadId],
                        ident = it[SøknadTabell.ident],
                        tilstand = Tilstand.valueOf(it[tilstand]),
                    )
                }.firstOrNull()
        }

    fun slett(
        søknadId: UUID,
        ident: String,
    ): Int =
        transaction {
            val antallSlettedeRader =
                SøknadTabell.deleteWhere {
                    (SøknadTabell.søknadId eq søknadId) and (SøknadTabell.ident eq ident)
                }
            quizOpplysningRepository.slett(søknadId)

            antallSlettedeRader
        }

    /**
     * Sletter søknaden bare hvis den fortsatt er en påbegynt manuell søknad i databasen.
     * Sjekken og slettingen skjer i samme SQL-setning, slik at en samtidig innsending ikke kan
     * journalføre søknaden mellom sjekk og sletting. Seksjoner slettes via ON DELETE CASCADE.
     */
    fun slettPåbegyntManuellSøknad(søknadId: UUID): Boolean =
        transaction {
            val antallSlettedeRader =
                SøknadTabell.deleteWhere {
                    (SøknadTabell.søknadId eq søknadId) and
                        (SøknadTabell.kilde eq Kilde.MANUELL.name) and
                        (tilstand eq PÅBEGYNT.name)
                }
            if (antallSlettedeRader > 0) {
                quizOpplysningRepository.slett(søknadId)
            }

            antallSlettedeRader > 0
        }

    fun verifiserAtSøknadEksistererOgTilhørerIdent(
        søknadId: UUID,
        ident: String,
    ) {
        transaction {
            val identSomEierSøknad =
                SøknadTabell
                    .select(SøknadTabell.ident)
                    .where { SøknadTabell.søknadId eq søknadId }
                    .map { it[SøknadTabell.ident] }
                    .firstOrNull()
            requireNotNull(identSomEierSøknad) { "Fant ikke søknad med ID $søknadId" }
            require(identSomEierSøknad == ident) { "Søknad $søknadId tilhører ikke identen som gjør kallet" }
        }
    }

    fun verifiserAtSøknadHarForventetTilstand(
        søknadId: UUID,
        forventetTilstand: Tilstand,
    ) {
        transaction {
            val tilstand =
                SøknadTabell
                    .select(tilstand)
                    .where { SøknadTabell.søknadId eq søknadId }
                    .map { it[tilstand] }
                    .firstOrNull()
            requireNotNull(tilstand) { "Fant ikke søknad med ID $søknadId" }
            check(forventetTilstand.name == tilstand) {
                "Søknad $søknadId har en annen tilstand ($tilstand) enn forventet (${forventetTilstand.name})"
            }
        }
    }

    fun verifiserAtSøknadenHarEnAvTilstandene(
        søknadId: UUID,
        forventedeTilstander: List<Tilstand>,
    ) {
        transaction {
            val tilstand =
                SøknadTabell
                    .select(tilstand)
                    .where { SøknadTabell.søknadId eq søknadId }
                    .map { it[tilstand] }
                    .firstOrNull()
            requireNotNull(tilstand) { "Fant ikke søknad med ID $søknadId" }
            check(forventedeTilstander.map { it.name }.contains(tilstand)) {
                "Søknad $søknadId har en annen tilstand ($tilstand) enn forventet (${forventedeTilstander.map { it.name }})"
            }
        }
    }

    fun slettSøknadSomSystem(
        søknadId: UUID,
        ident: String,
        slettetTidspunkt: LocalDateTime = now(),
    ) = transaction {
        verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
        SøknadTabell.update({ SøknadTabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) }) {
            it[SøknadTabell.slettetTidspunkt] = slettetTidspunkt
            it[SøknadTabell.tilstand] = SLETTET_AV_SYSTEM.name
        }
    }

    fun markerSøknadSomInnsendt(
        søknadId: UUID,
        ident: String,
        innsendtTidspunkt: LocalDateTime,
    ) {
        transaction {
            verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
            SøknadTabell.update({ SøknadTabell.søknadId eq søknadId }) {
                it[tilstand] = INNSENDT.name
                it[SøknadTabell.innsendtTidspunkt] = innsendtTidspunkt
            }
        }
    }

    fun markerSøknadSomJournalført(
        søknadId: UUID,
        ident: String,
        journalpostId: String,
        journalførtTidspunkt: LocalDateTime,
    ) {
        transaction {
            verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
            SøknadTabell.update({ SøknadTabell.søknadId eq søknadId }) {
                it[tilstand] = JOURNALFØRT.name
                it[SøknadTabell.journalpostId] = journalpostId
                it[SøknadTabell.journalførtTidspunkt] = journalførtTidspunkt
            }
        }
    }

    fun markerSøknadSomOppdatert(
        søknadId: UUID,
        ident: String,
        oppdatertTidspunkt: LocalDateTime = now(),
    ) = transaction {
        verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
        SøknadTabell.update({ SøknadTabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) }) {
            it[SøknadTabell.oppdatertTidspunkt] = dateTimeLiteral(oppdatertTidspunkt)
        }
    }

    fun hentAlleSøknaderSomErPåbegyntOgIkkeOppdatertPå7Dager(): List<Søknad> =
        transaction {
            SøknadTabell
                .selectAll()
                .where {
                    tilstand eq PÅBEGYNT.name and (
                        SøknadTabell.oppdatertTidspunkt.isNotNull() and (
                            SøknadTabell.oppdatertTidspunkt lessEq
                                now().minusDays(
                                    7,
                                )
                        )
                            or (
                                SøknadTabell.oppdatertTidspunkt.isNull() and (
                                    SøknadTabell.opprettet lessEq
                                        now().minusDays(
                                            7,
                                        )
                                )
                            )
                    )
                }
                // Manuelt registrerte papirsøknader slettes ikke automatisk. Sletting sender hendelser
                // som når innbygger, og utkastet tilhører saksbehandler.
                .andWhere { SøknadTabell.kilde neq Kilde.MANUELL.name }
                .map { mapToSøknad(it) }
                .toList()
        }

    private fun mapToSøknad(
        resultRow: ResultRow,
        medOpplysninger: Boolean = true,
    ) = Søknad(
        søknadId = resultRow[SøknadTabell.søknadId],
        ident = resultRow[SøknadTabell.ident],
        tilstand = Tilstand.valueOf(resultRow[tilstand]),
        opplysninger =
            if (medOpplysninger) quizOpplysningRepository.hentAlle(resultRow[SøknadTabell.søknadId]) else emptyList(),
        oppdatertTidspunkt = resultRow[SøknadTabell.oppdatertTidspunkt],
        innsendtTidspunkt = resultRow[SøknadTabell.innsendtTidspunkt],
        journalpostId = resultRow[journalpostId],
        journalførtTidspunkt = resultRow[SøknadTabell.journalførtTidspunkt],
        slettetTidspunkt = resultRow[SøknadTabell.slettetTidspunkt],
        kilde = Kilde.valueOf(resultRow[SøknadTabell.kilde]),
        opprettetAv = resultRow[SøknadTabell.opprettetAv],
        mottattDato = resultRow[SøknadTabell.mottattDato],
        fagsakId = resultRow[SøknadTabell.fagsakId],
    )

    fun hentSøknadIdFraJournalPostId(
        journalpostId: String,
        ident: String,
    ): UUID? =
        transaction {
            SøknadTabell
                .select(SøknadTabell.søknadId)
                .where { SøknadTabell.journalpostId eq journalpostId }
                .andWhere { SøknadTabell.ident eq ident }
                // Manuelle søknader får journalpostId (papirsøknadens) allerede ved opprettelse.
                // De skal bare bli funnet etter at saksbehandler har sendt dem inn (JOURNALFØRT).
                // Digitale søknader påvirkes ikke.
                .andWhere { (SøknadTabell.kilde neq Kilde.MANUELL.name) or (tilstand eq JOURNALFØRT.name) }
                .map { it[SøknadTabell.søknadId] }
                .firstOrNull()
        }

    fun lagreEttersendingJournalpostId(
        søknadId: UUID,
        journalpostId: String,
    ) {
        transaction {
            EttersendingJournalpostTabell.upsert(
                EttersendingJournalpostTabell.journalpostId,
                onUpdate = {
                    exposedLogger.info("Konflikt på journalpostId $journalpostId for søknadId $søknadId.")
                },
            ) {
                it[EttersendingJournalpostTabell.søknadId] = søknadId
                it[EttersendingJournalpostTabell.journalpostId] = journalpostId
            }
        }
    }

    fun hentSøknadIdFraEttersendingJournalpostId(
        journalpostId: String,
        ident: String,
    ): UUID? =
        transaction {
            EttersendingJournalpostTabell
                .innerJoin(SøknadTabell)
                .select(EttersendingJournalpostTabell.søknadId)
                .where { EttersendingJournalpostTabell.journalpostId eq journalpostId }
                .andWhere { SøknadTabell.ident eq ident }
                .map { it[EttersendingJournalpostTabell.søknadId] }
                .firstOrNull()
        }

    fun hentSoknaderForIdent(ident: String) =
        transaction {
            SøknadTabell
                .innerJoin(SeksjonV2Tabell)
                .leftJoin(SøknadStatusTabell)
                .select(
                    SøknadTabell.søknadId,
                    SøknadTabell.innsendtTidspunkt,
                    tilstand,
                    SøknadTabell.oppdatertTidspunkt,
                    SøknadStatusTabell.førteTil,
                ).where { SøknadTabell.ident eq ident }
                .andWhere { SøknadTabell.søknadId eq SeksjonV2Tabell.søknadId }
                // Manuelt registrerte papirsøknader skal ikke vises for innbygger
                .andWhere { SøknadTabell.kilde neq Kilde.MANUELL.name }
                .orderBy(SøknadStatusTabell.id, SortOrder.DESC)
                .distinctBy { it[SøknadTabell.søknadId] }
                .map {
                    SøknadForIdent(
                        søknadId = it[SøknadTabell.søknadId],
                        innsendtTimestamp = it[SøknadTabell.innsendtTidspunkt],
                        oppdatertTidspunkt = it[SøknadTabell.oppdatertTidspunkt],
                        status = it[SøknadTabell.tilstand],
                        søknadVedtak = it.getOrNull(SøknadStatusTabell.førteTil),
                    )
                }.toList()
        }
}

data class SøknadKobletTilJournalpost(
    val søknadId: UUID,
    val kilde: Kilde,
)

object SøknadTabell : IntIdTable("soknad") {
    val opprettet: Column<LocalDateTime> = datetime("opprettet").default(now())
    val søknadId: Column<UUID> = javaUUID("soknad_id")
    val ident: Column<String> = varchar("ident", 11)
    val tilstand: Column<String> = text("tilstand").default(PÅBEGYNT.name)
    val oppdatertTidspunkt: Column<LocalDateTime> = datetime("oppdatert_tidspunkt")
    val innsendtTidspunkt: Column<LocalDateTime> = datetime("innsendt_tidspunkt")
    val journalpostId: Column<String> = varchar("journalpost_id", 32)
    val journalførtTidspunkt: Column<LocalDateTime> = datetime("journalfort_tidspunkt")
    val slettetTidspunkt: Column<LocalDateTime> = datetime("slettet_tidspunkt")
    val kilde: Column<String> = text("kilde").default(Kilde.DIGITAL.name)
    val opprettetAv: Column<String?> = text("opprettet_av").nullable()
    val mottattDato: Column<LocalDate?> = date("mottatt_dato").nullable()
    val fagsakId: Column<String?> = text("fagsak_id").nullable()
}

object SøknadDataTabell : IntIdTable("soknad_data") {
    val opprettet: Column<LocalDateTime> = datetime("opprettet").default(now())
    val søknadId: Column<UUID> = javaUUID("soknad_id").references(SøknadTabell.søknadId)
    val soknadData: Column<JsonNode> =
        jsonb("soknad_data", { serializeSøknadData(it) }, { deserializeSøknadData(it) })
}

private fun serializeSøknadData(søknadData: JsonNode): String = objectMapper.writeValueAsString(søknadData)

private fun deserializeSøknadData(søknadData: String): JsonNode = objectMapper.readTree(søknadData)

object EttersendingJournalpostTabell : IntIdTable("ettersending_journalpost") {
    val opprettet: Column<LocalDateTime> = datetime("opprettet").default(now())
    val søknadId: Column<UUID> = javaUUID("soknad_id").references(SøknadTabell.søknadId)
    val journalpostId: Column<String> = varchar("journalpost_id", 32)
}
