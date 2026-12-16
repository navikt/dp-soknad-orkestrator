package no.nav.dagpenger.soknad.orkestrator.api.auth

import io.github.oshai.kotlinlogging.KotlinLogging

/**
 * Auditlogging av saksbehandlers oppslag og endringer på en persons søknad.
 *
 * 🔴 RØD SONE: Dette er bare en stub. Auditloggingen skal implementeres og kvalitetssikres av en utvikler.
 */
class Auditlogg {
    private companion object {
        private val logg = KotlinLogging.logger {}
    }

    @Suppress("UNUSED_PARAMETER")
    fun logg(
        navIdent: String,
        ident: String,
        handling: String,
    ) {
        // TODO rød sone: CEF/ArcSight. Skriv en CEF-formatert auditlinje (navIdent, ident, handling, tidspunkt, resultat)
        //  til auditloggen (Nais audit-logging), og avklar om avviste forespørsler også skal logges.
        //  Ident skal aldri skrives til vanlig logg.
        logg.info { "Auditlogg (stub): saksbehandler utførte handling '$handling'" }
    }
}
