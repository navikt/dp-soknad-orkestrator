package no.nav.dagpenger.soknad.orkestrator.arbeidsforhold

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import no.nav.dagpenger.soknad.orkestrator.api.auth.ident
import no.nav.dagpenger.soknad.orkestrator.api.auth.jwt

internal fun Application.arbeidsforholdApi(arbeidsforholdService: ArbeidsforholdService) {
    routing {
        authenticate("tokenX") {
            route("/arbeidsforhold") {
                get {
                    val ident = call.ident()
                    val token = call.request.jwt()
                    val arbeidsforhold = arbeidsforholdService.hentArbeidsforhold(ident, token)
                    call.respond(HttpStatusCode.OK, arbeidsforhold)
                }
            }
        }
    }
}
