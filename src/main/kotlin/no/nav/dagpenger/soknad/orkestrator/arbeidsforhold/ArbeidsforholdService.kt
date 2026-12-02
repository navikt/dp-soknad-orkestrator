package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.LocalDate

class ArbeidsforholdService(
    val aaregKlient: AaregKlient,
    val enhetsregisterKlient: EnhetsregisterKlient,
) {
    private val mapper = jacksonObjectMapper()

    suspend fun hentArbeidsforhold(
        fnr: String,
        token: String,
    ): List<Arbeidsforhold> {
        val arbeidsforholdResponse = aaregKlient.hentArbeidsforhold(fnr, token)
        val arbeidsforhold: List<Arbeidsforhold> =
            mapper
                .readTree(arbeidsforholdResponse)
                .values()
                .map {
                    toArbeidsforhold(it)
                }.plus(
                    Arbeidsforhold(
                        id = "dummy",
                        organisasjonsnummer = "991644474",
                        organisasjonsnavn = "",
                        startdato = LocalDate.now(),
                        sluttdato = LocalDate.now(),
                        sluttårsak = "dummy",
                        arbeidstidsordning = "Ukjent",
                    ),
                )
        arbeidsforhold.map {
            it.organisasjonsnavn = enhetsregisterKlient.hentOrganisasjon(it.organisasjonsnummer!!)
        }
        return arbeidsforhold
    }

    private fun toArbeidsforhold(aaregArbeidsforhold: JsonNode): Arbeidsforhold =
        Arbeidsforhold(
            id = aaregArbeidsforhold["navArbeidsforholdId"].asString(),
            organisasjonsnummer = toOrganisasjonsnummer(aaregArbeidsforhold["arbeidssted"]),
            organisasjonsnavn = "",
            startdato = aaregArbeidsforhold["ansettelsesperiode"]["startdato"].asLocalDate(),
            sluttdato = aaregArbeidsforhold["ansettelsesperiode"]["sluttdato"].asNullableLocalDate(),
            sluttårsak =
                aaregArbeidsforhold["ansettelsesperiode"]
                    .get("sluttaarsak")
                    ?.get("kode")
                    ?.asString(),
            arbeidstidsordning =
                aaregArbeidsforhold["ansettelsesdetaljer"]
                    .firstOrNull()
                    ?.get("arbeidstidsordning")
                    ?.get("kode")
                    ?.asString() ?: "Ukjent",
            permitteringer =
                aaregArbeidsforhold["permitteringer"]
                    ?.values()
                    ?.map {
                        Permittering(
                            kode = it["type"]["kode"].asString(),
                            startdato = it["startdato"].asLocalDate(),
                            prosent = it["prosent"].asDouble(),
                        )
                    } ?: emptyList(),
        )

    private fun JsonNode?.asLocalDate(): LocalDate =
        this?.asString()?.let { LocalDate.parse(it) } ?: throw IllegalArgumentException("Dato kan ikke være null")

    private fun JsonNode?.asNullableLocalDate(): LocalDate? =
        this?.takeUnless { it.isNull || it.isMissingNode }?.asString()?.let(LocalDate::parse)

    private fun toOrganisasjonsnummer(arbeidssted: JsonNode?): String? =
        arbeidssted
            ?.get("identer")
            ?.firstOrNull { it["type"].asString() == "ORGANISASJONSNUMMER" }
            ?.get("ident")
            ?.asString()
}
