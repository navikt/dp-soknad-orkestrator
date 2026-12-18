package no.nav.dagpenger.soknad.orkestrator.søknad

import com.github.navikt.tbd_libs.rapids_and_rivers.isMissingOrNull
import com.github.navikt.tbd_libs.rapids_and_rivers_api.RapidsConnection
import io.github.oshai.kotlinlogging.KotlinLogging
import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.metrikker.SøknadMetrikker
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadPersonaliaRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadRepository
import no.nav.dagpenger.soknad.orkestrator.søknad.melding.MeldingOmSøknadInnsendt
import no.nav.dagpenger.soknad.orkestrator.søknad.melding.MeldingOmSøknadKlarTilJournalføring
import no.nav.dagpenger.soknad.orkestrator.søknad.melding.MeldingOmSøknadSlettet
import no.nav.dagpenger.soknad.orkestrator.søknad.melding.SøknadEndretTilstandMelding
import no.nav.dagpenger.soknad.orkestrator.søknad.seksjon.SeksjonRepository
import no.nav.dagpenger.soknad.orkestrator.utils.erBoolean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime
import java.util.UUID

class SøknadService(
    private val søknadRepository: SøknadRepository,
    private val søknadPersonaliaRepository: SøknadPersonaliaRepository,
    private val seksjonRepository: SeksjonRepository,
) {
    private companion object {
        private val logg = KotlinLogging.logger {}
        private val sikkerlogg = KotlinLogging.logger("tjenestekall.SøknadService")
        private val jsonMapper = JsonMapper.builder().build()
    }

    private lateinit var rapidsConnection: RapidsConnection

    fun setRapidsConnection(rapidsConnection: RapidsConnection) {
        this.rapidsConnection = rapidsConnection
    }

    fun søknadFinnes(søknadId: UUID) = søknadRepository.hent(søknadId) != null

    fun erManuellSøknad(søknadId: UUID) = søknadRepository.hentKilde(søknadId) == Kilde.MANUELL

    fun publiserMeldingOmSøknadInnsendt(
        søknadId: UUID,
        ident: String,
    ) {
        rapidsConnection.publish(ident, MeldingOmSøknadInnsendt(søknadId, ident).asMessage().toJson())
        SøknadMetrikker.varslet.inc()

        logg.info { "Publiserte melding om ny søknad med søknadId: $søknadId" }
        sikkerlogg.info { "Publiserte melding om ny søknad med søknadId: $søknadId og ident: $ident" }
    }

    internal fun slettSøknadOgInkrementerMetrikk(
        søknadId: UUID,
        ident: String,
        kilde: String,
    ) {
        val søknad =
            søknadRepository.hent(søknadId)

        if (søknad == null) {
            logg.warn { "Kunne ikke finne søknad med søknadId: $søknadId for sletting" }
            return
        }

        if (søknad.tilstand != Tilstand.PÅBEGYNT) {
            logg.warn { "Søknad med søknadId: $søknadId er i tilstand ${søknad.tilstand}, og skal ikke slettes" }
            return
        }

        søknadRepository.slett(søknadId, ident)

        sendEndretTilstandTilSlettetMelding(søknadId, ident, søknad)

        SøknadMetrikker.slettet.labelValues(kilde).inc()
        logg.info { "Slettet søknad med søknadId: $søknadId" }
        sikkerlogg.info { "Slettet søknad med søknadId: $søknadId og ident: $ident" }
    }

    fun opprett(ident: String): UUID {
        val søknadId = søknadRepository.opprett(Søknad(ident = ident))
        SøknadMetrikker.opprettet.inc()
        logg.info { "Opprettet søknad med søknadId $søknadId" }
        sikkerlogg.info { "Opprettet søknad med søknadId $søknadId for $ident" }

        val varslePåbegyntMelding =
            SøknadEndretTilstandMelding(
                søknadId = søknadId,
                ident = ident,
                forrigeTilstand = "UnderOpprettelse",
                nyTilstand = Tilstand.PÅBEGYNT.name,
            )
        rapidsConnection.publish(
            ident,
            varslePåbegyntMelding.asMessage().toJson(),
        )

        logg.info { "Publiserte endret tilstand til Påbegynt melding for $søknadId" }
        sikkerlogg.info { "Publiserte endret tilstand til Påbegynt melding for $søknadId av $ident: $varslePåbegyntMelding" }

        return søknadId
    }

    fun sendInn(
        søknadId: UUID,
        ident: String,
    ) {
        logg.info { "Søknad $søknadId sendt inn" }
        sikkerlogg.info { "Søknad $søknadId sendt inn av $ident" }

        val melding = MeldingOmSøknadKlarTilJournalføring(søknadId, ident)

        rapidsConnection.publish(ident, melding.asMessage().toJson())
        SøknadMetrikker.mottatt.labelValues("ny").inc()

        logg.info { "Publiserte melding om søknad klar til journalføring med søknadId: $søknadId" }
        sikkerlogg.info { "Publiserte melding om søknad klar til journalføring med søknadId: $søknadId og ident: $ident" }
    }

    fun lagrePersonalia(søknadPersonalia: SøknadPersonalia) = søknadPersonaliaRepository.lagre(søknadPersonalia)

    fun slettSøknaderSomErPåbegyntOgIkkeOppdatertPå7Dager() {
        val søknader = søknadRepository.hentAlleSøknaderSomErPåbegyntOgIkkeOppdatertPå7Dager()
        logg.info {
            "Fant ${søknader.size} søknad${if (søknader.size != 1) "er" else ""} som er i tilstand PÅBEGYNT, og som ikke er oppdatert på 7 dager"
        }
        søknader.forEach { søknad ->
            seksjonRepository.slettAlleSeksjoner(søknad.søknadId, søknad.ident)
            søknadRepository.slettSøknadSomSystem(søknad.søknadId, søknad.ident)
            sendSøknadSlettetMelding(søknad.søknadId, søknad.ident)

            sendEndretTilstandTilSlettetMelding(søknad.søknadId, søknad.ident, søknad)

            SøknadMetrikker.slettet.labelValues("ny").inc()
            sikkerlogg.info { "Automatisk jobb slettet søknad ${søknad.søknadId} og tilhørende seksjoner opprettet av ${søknad.ident}" }
        }
    }

    private fun sendEndretTilstandTilSlettetMelding(
        søknadId: UUID,
        ident: String,
        søknad: Søknad,
    ) {
        val varsleOmEndringTilstandTilSlettet =
            SøknadEndretTilstandMelding(
                søknadId = søknadId,
                ident = ident,
                forrigeTilstand = søknad.tilstand.name,
                nyTilstand = "Slettet",
            )
        rapidsConnection.publish(
            søknad.ident,
            varsleOmEndringTilstandTilSlettet.asMessage().toJson(),
        )
    }

    private fun sendSøknadSlettetMelding(
        søknadId: UUID,
        ident: String,
    ) {
        val slettetSøknadMelding = MeldingOmSøknadSlettet(søknadId, ident)
        rapidsConnection.publish(ident, slettetSøknadMelding.asMessage().toJson())
    }

    fun hentDokumentasjonskrav(
        søknadId: UUID,
        ident: String,
    ) = seksjonRepository.hentDokumentasjonskrav(søknadId, ident)

    fun hentLagredeSeksjonIder(
        søknadId: UUID,
        ident: String,
    ): List<String> = seksjonRepository.hentSeksjonIdForAlleLagredeSeksjoner(søknadId, ident)

    fun finnSendSenereDokumentasjonskraveneForEnSøknad(
        søknadId: UUID,
        ident: String,
    ): List<String> =
        seksjonRepository
            .hentDokumentasjonskrav(søknadId, ident)
            .flatMap { dokumentasjonskrav ->
                jsonMapper
                    .readTree(dokumentasjonskrav)
                    .toList()
                    .filter { rootNode ->
                        rootNode.findValue("svar")?.asString() == "dokumentkravSvarSenderSenere"
                    }
            }.map { it.toString() }

    fun opprettDokumenterFraDokumentasjonskrav(
        søknadId: UUID,
        ident: String,
    ): List<Dokument> =
        seksjonRepository
            .hentDokumentasjonskrav(søknadId, ident)
            .flatMap { dokumentasjonskrav ->
                jsonMapper
                    .readTree(dokumentasjonskrav)
                    .toList()
                    .mapNotNull { rootNode ->
                        rootNode
                            .findValue("bundle")
                            ?.let { bundleNode ->
                                if (!bundleNode.isEmpty) {
                                    Dokument(
                                        rootNode.at("/skjemakode").textValue(),
                                        listOf(
                                            Dokumentvariant(
                                                filnavn = bundleNode.at("/filnavn").textValue(),
                                                urn = bundleNode.at("/urn").textValue(),
                                                variant = "ARKIV",
                                                type = "PDF",
                                            ),
                                        ),
                                    )
                                } else {
                                    null
                                }
                            }
                    }
            }

    fun hentSistOppdatertTidspunkt(søknadId: UUID): LocalDateTime? = søknadRepository.hent(søknadId)?.oppdatertTidspunkt

    fun hentSøknaderForIdent(ident: String): List<SøknadForIdent> {
        val alleSøknaderForSøkeren = søknadRepository.hentSoknaderForIdent(ident)
        alleSøknaderForSøkeren.forEach {
            val skjemakode = finnSkjemaKode(ident, it.søknadId, forventetFullførtSøknad = false)
            val tittel = hentTittelForSkjemaKode(skjemakode)
            it.tittel = tittel
            it.manglendeDokumentasjonskrav = finnSendSenereDokumentasjonskraveneForEnSøknad(it.søknadId, ident)
        }
        return alleSøknaderForSøkeren
    }

    private fun hentTittelForSkjemaKode(skjemakode: String) =
        when (skjemakode) {
            "04-16.04" -> "Søknad om gjenopptak av dagpenger ved permittering"
            "04-01.04" -> "Søknad om dagpenger ved permittering"
            "04-16.03" -> "Søknad om gjenopptak av dagpenger"
            "04-01.03" -> "Søknad om dagpenger (ikke permittert)"
            else -> "Søknad om dagpenger"
        }

    fun finnSkjemaKode(
        ident: String,
        søknadId: UUID,
        forventetFullførtSøknad: Boolean = true,
    ): String {
        val permittert = erSøkerenPermittert(ident, søknadId, forventetFullførtSøknad)
        val gjenopptak = erSøknadGjenopptak(ident, søknadId, forventetFullførtSøknad)

        return when {
            permittert && gjenopptak -> "04-16.04"
            permittert && !gjenopptak -> "04-01.04"
            !permittert && gjenopptak -> "04-16.03"
            else -> "04-01.03"
        }
    }

    private fun erSøkerenPermittert(
        ident: String,
        søknadId: UUID,
        forventetFullførtSøknad: Boolean,
    ): Boolean {
        val seksjonsSvar =
            try {
                seksjonRepository.hentSeksjonsvar(
                    søknadId = søknadId,
                    ident = ident,
                    seksjonId = "arbeidsforhold",
                )
            } catch (e: IllegalStateException) {
                logg.info {
                    "Fant ikke seksjonsvar for arbeidsforhold med søknadId-en: $søknadId"
                }
                return false
            }

        if (seksjonsSvar == null && !forventetFullførtSøknad) {
            return false
        }

        objectMapper.readTree(seksjonsSvar)?.let { seksjonsJson ->
            seksjonsJson.findPath("registrerteArbeidsforhold")?.let {
                if (!it.isMissingOrNull()) {
                    return it.any { arbeidsforhold ->
                        arbeidsforhold["hvordanHarDetteArbeidsforholdetEndretSeg"]?.asString() == "jegErPermittert"
                    }
                }
            }
        } ?: return false

        return false
    }

    private fun erSøknadGjenopptak(
        ident: String,
        søknadId: UUID,
        forventetFullførtSøknad: Boolean,
    ): Boolean {
        val seksjonsvar =
            try {
                seksjonRepository.hentSeksjonsvar(
                    søknadId,
                    ident,
                    "din-situasjon",
                )
            } catch (e: IllegalStateException) {
                logg.info {
                    "Fant ikke seksjonsvar for din-situasjon med søknadId-en: $søknadId"
                }
                return false
            }

        if (seksjonsvar == null && !forventetFullførtSøknad) {
            return false
        }

        objectMapper.readTree(seksjonsvar).let { seksjonsJson ->
            val dagpengerFraDato = seksjonsJson.findPath("harDuMottattDagpengerFraNavILøpetAvDeSiste52Ukene")
            if (!dagpengerFraDato.isMissingOrNull()) {
                return dagpengerFraDato.erBoolean()
            }
        }
        return false
    }

    fun erSøknadFerdigBesvart(
        søknadId: UUID,
        ident: String,
    ): Boolean {
        val dokumentasjonskrav = seksjonRepository.hentDokumentasjonskrav(søknadId, ident)
        if (dokumentasjonskrav.isEmpty()) {
            return true
        }
        val alleDokumentasjonskravBesvart =
            dokumentasjonskrav.all { dokumentasjonskravJson ->
                objectMapper.readTree(dokumentasjonskravJson).all { dokumentasjonskravNode ->
                    val svar = dokumentasjonskravNode.path("svar")
                    !svar.isMissingOrNull() && erDokumentasjonskravetBesvart(dokumentasjonskravNode, svar.asString())
                }
            }
        return alleDokumentasjonskravBesvart
    }

    private fun erDokumentasjonskravetBesvart(
        dokumentasjonskravNode: JsonNode,
        svar: String,
    ): Boolean =
        when (svar) {
            "dokumentkravSvarSenderSenere" -> {
                false
            }

            "dokumentkravSvarSendNå", "dokumentkravEttersendt" -> {
                val filer = dokumentasjonskravNode.path("filer")
                filer.isArray && !filer.isEmpty && !dokumentasjonskravNode.path("bundle").isMissingOrNull()
            }

            else -> {
                true
            }
        }

    fun finnInnsendtTidspunkt(
        ident: String,
        søknadId: UUID,
    ): LocalDateTime? {
        val søknad = requireNotNull(søknadRepository.hent(søknadId)) { "Fant ikke søknad med id $søknadId" }

        require(søknad.ident == ident) { "Søknad med id $søknadId tilhører ikke identen" }

        if (søknad.innsendtTidspunkt == null) {
            logg.warn { "Søknad med id $søknadId har ikke innsendtTidspunkt" }
        }

        return søknad.innsendtTidspunkt
    }
}
