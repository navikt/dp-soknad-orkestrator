package no.nav.dagpenger.soknad.orkestrator.api.auth

import io.ktor.http.auth.HttpAuthHeader
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authentication
import io.ktor.server.auth.jwt.JWTCredential
import io.ktor.server.auth.jwt.JWTPayloadHolder
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.parseAuthorizationHeader
import io.ktor.server.request.ApplicationRequest
import no.nav.dagpenger.soknad.orkestrator.api.auth.AuthFactory.issuerFromString

internal fun validator(jwtCredential: JWTCredential): JWTPrincipal {
    requirePid(jwtCredential)
    return JWTPrincipal(jwtCredential.payload)
}

internal fun ApplicationCall.ident(): String = requireNotNull(this.authentication.principal<JWTPrincipal>()) { "Ikke autentisert" }.fnr

internal val JWTPrincipal.fnr get(): String = requirePid(this)

private fun requirePid(credential: JWTPayloadHolder): String =
    requireNotNull(credential.payload.claims["pid"]?.asString()) { "Token må inneholde fødselsnummer for personen i claim 'pid'" }

internal fun ApplicationRequest.jwt(): String =
    this.parseAuthorizationHeader().let { authHeader ->
        (authHeader as? HttpAuthHeader.Single)?.blob ?: throw IllegalArgumentException("JWT not found")
    }

/**
 * Det innkommende bearer-tokenet uten "Bearer "-prefiks, eller null hvis Authorization-headeren mangler,
 * ikke kan parses eller ikke er et bearer-token.
 */
internal fun ApplicationRequest.bearerTokenOrNull(): String? =
    runCatching { parseAuthorizationHeader() }
        .getOrNull()
        .let { it as? HttpAuthHeader.Single }
        ?.takeIf { it.authScheme.equals("Bearer", ignoreCase = true) }
        ?.blob

internal fun ApplicationCall.optionalIdent(): String? =
    requireNotNull(this.authentication.principal<JWTPrincipal>()).payload.claims["pid"]?.asString()

internal fun ApplicationCall.navIdent(): String =
    requireNotNull(
        this.authentication
            .principal<JWTPrincipal>()
            ?.payload
            ?.getClaim("NAVident")
            ?.asString(),
    ) {
        "Token må inneholde NAVident for saksbehandler"
    }

internal fun ApplicationCall.issuer() =
    issuerFromString(
        this.authentication
            .principal<JWTPrincipal>()
            ?.payload
            ?.issuer,
    )
