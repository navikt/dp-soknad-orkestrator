package no.nav.dagpenger.soknad.orkestrator.barn

import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.http.HttpHeaders
import no.nav.dagpenger.pdl.PDLPerson
import no.nav.dagpenger.pdl.PersonOppslagBolk
import no.nav.dagpenger.pdl.adresse.AdresseMapper
import no.nav.dagpenger.pdl.adresse.AdresseVisitor
import no.nav.dagpenger.pdl.adresse.PDLAdresse
import no.nav.dagpenger.soknad.orkestrator.barn.BarnService.Iso3LandkodeMapper.UKJENT
import java.time.LocalDate

class BarnService(
    private val personOppslagBolk: PersonOppslagBolk,
    private val tokenProvider: () -> String,
) {
    private val sikkerLogg = KotlinLogging.logger("tjenestekall")

    /**
     * Henter barn under 18 år. Uten [påDato] gjelder alderen i dag. Med [påDato] tas bare barn som er under 18 år
     * på den datoen med, for eksempel datoen en papirsøknad ble mottatt.
     */
    suspend fun hentBarn(
        fnr: String,
        påDato: LocalDate? = null,
    ): List<BarnDto> =
        try {
            personOppslagBolk
                .hentBarn(
                    fnr,
                    mapOf(
                        HttpHeaders.Authorization to "Bearer ${tokenProvider.invoke()}",
                        "behandlingsnummer" to "B286",
                    ),
                ).map { mapToBarn(it) }
                .filter { barn ->
                    if (påDato == null) barn.alder < 18 else barn.fødselsdato.plusYears(18).isAfter(påDato)
                }
        } catch (e: Exception) {
            sikkerLogg.error(e) { "Feil under utehenting av barn fra PDL for fnr $fnr." }
            throw e
        }

    internal fun mapToBarn(pdlPerson: PDLPerson): BarnDto =
        try {
            BarnDto(
                fornavn = pdlPerson.fornavn,
                mellomnavn = pdlPerson.mellomnavn ?: "",
                etternavn = pdlPerson.etternavn,
                fødselsdato = pdlPerson.fodselsdato,
                alder = pdlPerson.alder,
                bostedsland =
                    AdresseVisitor(pdlPerson).bostedsadresse?.let { bostedsAdresse ->
                        Iso3LandkodeMapper.formatertAdresse(
                            bostedsAdresse,
                        )
                    } ?: UKJENT,
            )
        } catch (e: PDLPerson.PDLException) {
            if (e.message == "Ingen fodselsnummer funnet") {
                sikkerLogg.warn(e) { "Fant barn uten fødselsnummer." }
            }
            throw e
        }

    internal object Iso3LandkodeMapper : AdresseMapper<String>() {
        const val NORGE = "NOR"
        const val UKJENT = "XUK"

        private fun String?.landkode() = this ?: UKJENT

        override fun formatertAdresse(pdlAdresse: PDLAdresse.MatrikkelAdresse) = NORGE

        override fun formatertAdresse(pdlAdresse: PDLAdresse.PostAdresseIFrittFormat) = NORGE

        override fun formatertAdresse(pdlAdresse: PDLAdresse.PostboksAdresse) = NORGE

        override fun formatertAdresse(pdlAdresse: PDLAdresse.TomAdresse) = UKJENT

        override fun formatertAdresse(pdlAdresse: PDLAdresse.UtenlandsAdresseIFrittFormat) = pdlAdresse.landKode.landkode()

        override fun formatertAdresse(pdlAdresse: PDLAdresse.UtenlandskAdresse) = pdlAdresse.landKode.landkode()

        override fun formatertAdresse(pdlAdresse: PDLAdresse.VegAdresse) = NORGE
    }
}
