package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.github.oshai.kotlinlogging.KotlinLogging
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.LocalDate

class ArbeidsforholdService(
    val aaregKlient: AaregKlient,
    val enhetsregisterKlient: EnhetsregisterKlient,
) {
    private companion object {
        private val logger = KotlinLogging.logger {}
        private val sikkerlogg = KotlinLogging.logger("tjenestekall.ArbeidsforholdService")
    }

    private val mapper = jacksonObjectMapper()

    suspend fun hentArbeidsforhold(
        fnr: String,
        token: String,
    ): List<Arbeidsforhold> {
        val arbeidsforholdResponse = aaregKlient.hentArbeidsforhold(fnr, token)
        val organisasjonsnavn = mutableMapOf<String, String>()
        val arbeidsforhold: List<Arbeidsforhold> =
            mapper
                .readTree(arbeidsforholdResponse)
                .values()
                .map {
                    toArbeidsforhold(it)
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

    private fun toArbeidsforhold(aaregArbeidsforhold: JsonNode): Arbeidsforhold =
        Arbeidsforhold(
            id = aaregArbeidsforhold["navArbeidsforholdId"].asString(),
            arbeidsgiverIdent = hentArbeidsgiverIdent(aaregArbeidsforhold["arbeidssted"]),
            arbeidsgiverNavn = "",
            startdato = aaregArbeidsforhold["ansettelsesperiode"]["startdato"].asLocalDate(),
            sluttdato = aaregArbeidsforhold["ansettelsesperiode"]["sluttdato"].asNullableLocalDate(),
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
