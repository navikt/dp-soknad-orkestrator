package no.nav.dagpenger.soknad.orkestrator.søknad.seksjon

import no.nav.dagpenger.soknad.orkestrator.søknad.Tilstand
import no.nav.dagpenger.soknad.orkestrator.søknad.Tilstand.PÅBEGYNT
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadTabell
import org.jetbrains.exposed.v1.core.SortOrder.ASC
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.notLike
import org.jetbrains.exposed.v1.core.stringLiteral
import org.jetbrains.exposed.v1.javatime.dateTimeLiteral
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import java.time.LocalDateTime
import java.time.LocalDateTime.now
import java.util.UUID
import javax.sql.DataSource

class SeksjonRepository(
    dataSource: DataSource,
    val søknadRepository: SøknadRepository,
) {
    val database = Database.connect(dataSource)

    fun lagre(
        søknadId: UUID,
        ident: String,
        seksjonId: String,
        seksjonsvar: String,
        dokumentasjonskrav: String? = null,
        pdfGrunnlag: String,
    ) {
        transaction {
            søknadRepository.verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
            søknadRepository.verifiserAtSøknadHarForventetTilstand(søknadId, PÅBEGYNT)

            SeksjonV2Tabell.upsert(
                SeksjonV2Tabell.søknadId,
                SeksjonV2Tabell.seksjonId,
                onUpdate = {
                    it[SeksjonV2Tabell.seksjonsvar] = stringLiteral(seksjonsvar)
                    it[SeksjonV2Tabell.pdfGunnlag] = stringLiteral(pdfGrunnlag)
                    it[SeksjonV2Tabell.oppdatert] = dateTimeLiteral(now())
                    if (dokumentasjonskrav != null) {
                        it[SeksjonV2Tabell.dokumentasjonskrav] = stringLiteral(dokumentasjonskrav)
                    } else {
                        it[SeksjonV2Tabell.dokumentasjonskrav] = null
                    }
                },
            ) {
                it[SeksjonV2Tabell.søknadId] = søknadId
                it[SeksjonV2Tabell.seksjonId] = seksjonId
                it[SeksjonV2Tabell.seksjonsvar] = stringLiteral(seksjonsvar)
                if (dokumentasjonskrav != null) {
                    it[SeksjonV2Tabell.dokumentasjonskrav] = stringLiteral(dokumentasjonskrav)
                }
                it[SeksjonV2Tabell.pdfGunnlag] = stringLiteral(pdfGrunnlag)
            }

            søknadRepository.markerSøknadSomOppdatert(søknadId, ident)
        }
    }

    fun hentSeksjonsvar(
        søknadId: UUID,
        ident: String,
        seksjonId: String,
    ): String? =
        transaction {
            SeksjonV2Tabell
                .innerJoin(SøknadTabell)
                .select(SeksjonV2Tabell.seksjonsvar)
                .where {
                    SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) and (SeksjonV2Tabell.seksjonId eq seksjonId)
                }.map {
                    it[SeksjonV2Tabell.seksjonsvar]
                }.firstOrNull()
        }

    fun hentSeksjonsvarEllerKastException(
        ident: String,
        søknadId: UUID,
        seksjonId: String,
    ): String =
        transaction {
            hentSeksjonsvar(søknadId, ident, seksjonId)
                ?: throw IllegalStateException("Fant ingen seksjonsvar på $seksjonId for søknad $søknadId")
        }

    fun hentSeksjoner(
        søknadId: UUID,
        ident: String,
    ): List<Seksjon> =
        transaction {
            SeksjonV2Tabell
                .innerJoin(SøknadTabell)
                .select(SeksjonV2Tabell.seksjonsvar, SeksjonV2Tabell.seksjonId)
                .where { SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) }
                .map {
                    Seksjon(
                        seksjonId = it[SeksjonV2Tabell.seksjonId],
                        data = it[SeksjonV2Tabell.seksjonsvar],
                    )
                }.toList()
        }

    fun hentSeksjonForStatistikk(
        søknadId: UUID,
        ident: String,
    ): List<SeksjonMedTidstempler> =
        transaction {
            SeksjonV2Tabell
                .innerJoin(SøknadTabell)
                .select(
                    SeksjonV2Tabell.seksjonsvar,
                    SeksjonV2Tabell.seksjonId,
                    SeksjonV2Tabell.opprettet,
                    SeksjonV2Tabell.oppdatert,
                ).where {
                    SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) and (
                        SeksjonV2Tabell.seksjonId notLike
                            "dokumentasjon" and (SeksjonV2Tabell.seksjonId notLike "startside")
                    )
                }.map {
                    SeksjonMedTidstempler(
                        seksjonId = it[SeksjonV2Tabell.seksjonId],
                        data = it[SeksjonV2Tabell.seksjonsvar],
                        opprettet = it[SeksjonV2Tabell.opprettet],
                        oppdatert = it[SeksjonV2Tabell.oppdatert],
                    )
                }.toList()
        }

    fun hentSeksjonMetadata(
        søknadId: UUID,
        ident: String,
        seksjonId: String,
    ): SeksjonMetadata =
        transaction {
            SeksjonV2Tabell
                .innerJoin(SøknadTabell)
                .select(
                    SeksjonV2Tabell.seksjonsvar,
                    SeksjonV2Tabell.seksjonId,
                    SeksjonV2Tabell.opprettet,
                    SeksjonV2Tabell.oppdatert,
                ).where {
                    SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) and (SeksjonV2Tabell.seksjonId eq seksjonId)
                }.map {
                    SeksjonMetadata(
                        seksjonId = it[SeksjonV2Tabell.seksjonId],
                        opprettet = it[SeksjonV2Tabell.opprettet],
                        oppdatert = it[SeksjonV2Tabell.oppdatert],
                    )
                }.firstOrNull() ?: throw IllegalStateException("Fant ingen seksjon for søknad $søknadId")
        }

    fun hentSeksjonIdForAlleLagredeSeksjoner(
        søknadId: UUID,
        ident: String,
    ): List<String> =
        transaction {
            SeksjonV2Tabell
                .innerJoin(SøknadTabell)
                .select(SeksjonV2Tabell.seksjonId)
                .where { SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) }
                .map {
                    it[SeksjonV2Tabell.seksjonId]
                }.toList()
        }

    fun lagreDokumentasjonskrav(
        søknadId: UUID,
        ident: String,
        seksjonId: String,
        dokumentasjonskrav: String?,
    ) = transaction {
        søknadRepository.verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
        søknadRepository.verifiserAtSøknadHarForventetTilstand(søknadId, PÅBEGYNT)
        requireNotNull(hentSeksjonsvar(søknadId, ident, seksjonId)) { "Fant ikke seksjon med ID $seksjonId" }

        SeksjonV2Tabell.update({ SeksjonV2Tabell.søknadId eq søknadId and (SeksjonV2Tabell.seksjonId eq seksjonId) }) {
            if (dokumentasjonskrav != null) {
                it[SeksjonV2Tabell.dokumentasjonskrav] = stringLiteral(dokumentasjonskrav)
            } else {
                it[SeksjonV2Tabell.dokumentasjonskrav] = null
            }
            it[SeksjonV2Tabell.oppdatert] = dateTimeLiteral(now())
        }

        søknadRepository.markerSøknadSomOppdatert(søknadId, ident)
    }

    fun lagreDokumentasjonskravEttersending(
        søknadId: UUID,
        ident: String,
        seksjonId: String,
        dokumentasjonskrav: String?,
        oppdatertTidspunkt: LocalDateTime = now(),
    ) = transaction {
        søknadRepository.verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
        søknadRepository.verifiserAtSøknadenHarEnAvTilstandene(søknadId, listOf(Tilstand.INNSENDT, Tilstand.JOURNALFØRT))
        requireNotNull(hentSeksjonsvar(søknadId, ident, seksjonId)) { "Fant ikke seksjon med ID $seksjonId" }

        SeksjonV2Tabell.update({ SeksjonV2Tabell.søknadId eq søknadId and (SeksjonV2Tabell.seksjonId eq seksjonId) }) {
            if (dokumentasjonskrav != null) {
                it[SeksjonV2Tabell.dokumentasjonskrav] = stringLiteral(dokumentasjonskrav)
            } else {
                it[SeksjonV2Tabell.dokumentasjonskrav] = null
            }
            it[SeksjonV2Tabell.oppdatert] = dateTimeLiteral(oppdatertTidspunkt)
        }

        søknadRepository.markerSøknadSomOppdatert(søknadId, ident)
    }

    fun hentDokumentasjonskrav(
        søknadId: UUID,
        ident: String,
    ) = transaction {
        SeksjonV2Tabell
            .innerJoin(SøknadTabell)
            .select(SeksjonV2Tabell.dokumentasjonskrav)
            .where { SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) }
            .orderBy(SeksjonV2Tabell.opprettet)
            .map {
                it[SeksjonV2Tabell.dokumentasjonskrav]
            }.toList()
            .filterNotNull()
    }

    fun hentDokumentasjonskrav(
        søknadId: UUID,
        ident: String,
        seksjonId: String,
    ) = transaction {
        SeksjonV2Tabell
            .innerJoin(SøknadTabell)
            .select(SeksjonV2Tabell.dokumentasjonskrav)
            .where { SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) and (SeksjonV2Tabell.seksjonId eq seksjonId) }
            .map {
                it[SeksjonV2Tabell.dokumentasjonskrav]
            }.firstOrNull()
    }

    fun hentPdfGrunnlag(
        søknadId: UUID,
        ident: String,
    ): List<String> =
        transaction {
            SeksjonV2Tabell
                .innerJoin(SøknadTabell)
                .select(SeksjonV2Tabell.pdfGunnlag)
                .where { SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) }
                .orderBy(SeksjonV2Tabell.opprettet, ASC)
                .map {
                    it[SeksjonV2Tabell.pdfGunnlag]
                }.toList()
        }

    fun hentAllePdfGrunnlag(
        søknadId: UUID,
        ident: String,
    ): List<String> =
        transaction {
            SeksjonV2Tabell
                .innerJoin(SøknadTabell)
                .select(SeksjonV2Tabell.pdfGunnlag)
                .where { SeksjonV2Tabell.søknadId eq søknadId and (SøknadTabell.ident eq ident) }
                .orderBy(SeksjonV2Tabell.opprettet, ASC)
                .map {
                    it[SeksjonV2Tabell.pdfGunnlag]
                }.toList()
        }

    fun slettAlleSeksjoner(
        søknadId: UUID,
        ident: String,
    ) = transaction {
        søknadRepository.verifiserAtSøknadEksistererOgTilhørerIdent(søknadId, ident)
        SeksjonV2Tabell.deleteWhere { SeksjonV2Tabell.søknadId eq søknadId }
    }
}
