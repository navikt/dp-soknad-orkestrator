package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.LocalDate

data class ArbeidsforholdResponse(
    @get:JsonProperty("id")
    val id: String,
    @get:JsonProperty("startdato")
    val startdato: LocalDate,
    @get:JsonProperty("sluttdato")
    val sluttdato: LocalDate? = null,
    @get:JsonProperty("arbeidsgiverIdent")
    val arbeidsgiverIdent: String,
    @get:JsonProperty("organisasjonsnavn")
    val organisasjonsnavn: kotlin.String? = null,
)

data class Arbeidsforhold(
    val id: String,
    val arbeidsgiverIdent: String,
    var organisasjonsnavn: String? = "",
    val startdato: LocalDate,
    val sluttdato: LocalDate?,
) {
    internal fun toResponse(organisasjonsnavn: String?) =
        ArbeidsforholdResponse(
            id = id,
            startdato = startdato,
            sluttdato = sluttdato,
            arbeidsgiverIdent = arbeidsgiverIdent,
            organisasjonsnavn = organisasjonsnavn,
        )
}
