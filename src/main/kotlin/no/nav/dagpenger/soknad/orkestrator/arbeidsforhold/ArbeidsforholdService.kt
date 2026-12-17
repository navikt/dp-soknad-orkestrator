package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

class ArbeidsforholdService(
    val aaregKlient: AaregKlient,
    val enhetsregisterKlient: EnhetsregisterKlient,
    private val clock: Clock = Clock.system(OSLO_TIDSSONE),
) {
    private companion object {
        private val logger = KotlinLogging.logger {}
        private val sikkerlogg = KotlinLogging.logger("tjenestekall.ArbeidsforholdService")
        private val OSLO_TIDSSONE: ZoneId = ZoneId.of("Europe/Oslo")
        private const val MAKS_ALDER_AVSLUTTET_MÅNEDER = 36L
    }

    private val mapper = jacksonObjectMapper()

    suspend fun hentArbeidsforhold(
        fnr: String,
        token: String,
    ): List<Arbeidsforhold> {
        val arbeidsforholdResponse = aaregKlient.hentArbeidsforhold(fnr, token)
        val tidligsteSluttdato = LocalDate.now(clock).minusMonths(MAKS_ALDER_AVSLUTTET_MÅNEDER)
        val organisasjonsnavn = mutableMapOf<String, String>()
        val arbeidsforhold: List<Arbeidsforhold> =
            mapper
                .readTree(arbeidsforholdResponse)
                .values()
                .mapNotNull { aaregArbeidsforhold ->
                    val sluttdato = aaregArbeidsforhold["ansettelsesperiode"]?.get("sluttdato").asNullableLocalDate()
                    if (sluttdato != null && sluttdato.isBefore(tidligsteSluttdato)) {
                        null
                    } else {
                        toArbeidsforhold(aaregArbeidsforhold, sluttdato)
                    }
                }.onEach { forhold ->
                    forhold.arbeidsgiverIdent.let { ident ->
                        if (ident.length == 9) {
                            val organisasjonNavn =
                                organisasjonsnavn.getOrPut(ident) {
                                    enhetsregisterKlient.hentOrganisasjon(ident)
                                }
                            forhold.arbeidsgiverNavn =
                                if (organisasjonNavn.isNotEmpty()) {
                                    organisasjonNavn
                                } else {
                                    ident
                                }
                        } else if (ident.length == 11) {
                            forhold.arbeidsgiverNavn = ident
                        } else {
                            sikkerlogg.warn { "Arbeidsforhold har ugyldig arbeidsgiverIdent: ${forhold.arbeidsgiverIdent}" }
                            forhold.arbeidsgiverNavn = ident
                        }
                    }
                }
        return arbeidsforhold
    }

    private fun toArbeidsforhold(
        aaregArbeidsforhold: JsonNode,
        sluttdato: LocalDate?,
    ): Arbeidsforhold =
        Arbeidsforhold(
            id = aaregArbeidsforhold["navArbeidsforholdId"].asString(),
            arbeidsgiverIdent = hentArbeidsgiverIdent(aaregArbeidsforhold["arbeidssted"]),
            arbeidsgiverNavn = "",
            startdato = aaregArbeidsforhold["ansettelsesperiode"]["startdato"].asLocalDate(),
            sluttdato = sluttdato,
        )

    private fun JsonNode?.asLocalDate(): LocalDate =
        this?.asString()?.let { LocalDate.parse(it) } ?: throw IllegalArgumentException("Dato kan ikke være null")

    private fun JsonNode?.asNullableLocalDate(): LocalDate? =
        this?.takeUnless { it.isNull || it.isMissingNode }?.asString()?.let(LocalDate::parse)

    private fun hentArbeidsgiverIdent(arbeidssted: JsonNode?): String =
        arbeidssted
            ?.get("identer")
            ?.firstOrNull { it["type"].asString() == "ORGANISASJONSNUMMER" || it["type"].asString() == "FOLKEREGISTERIDENT" }
            ?.get("ident")
            ?.asString() ?: run {
            logger.warn { "Arbeidsforhold må ha organisasjonsnummer eller folkeregisterident" }
            ""
        }
}
