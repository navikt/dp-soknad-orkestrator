package no.nav.dagpenger.soknad.orkestrator.søknad

import java.util.UUID

/** Fagsystemet en fagsak hører til. Utledes fra formatet på fagsakId. */
enum class Fagsystem {
    // Arena-saksnummer: heltall fra 1 til Int.MAX_VALUE, uten ledende nuller
    ARENA,

    // Sak-ID fra dp-sak: UUID
    DAGPENGER,
}

private val arenaFagsakId = Regex("^[1-9][0-9]*$")
private val uuid = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/** Fagsystemet fagsakId hører til, eller null hvis formatet er ugyldig. */
fun fagsystemFor(fagsakId: String): Fagsystem? {
    val verdi = fagsakId.trim()
    return when {
        arenaFagsakId.matches(verdi) && (verdi.toIntOrNull() ?: 0) > 0 -> Fagsystem.ARENA
        uuid.matches(verdi) -> Fagsystem.DAGPENGER
        else -> null
    }
}

/** Trimmet fagsakId, med UUID i lowercase. Null hvis formatet er ugyldig. */
fun normaliserFagsakId(fagsakId: String): String? =
    when (fagsystemFor(fagsakId)) {
        Fagsystem.ARENA -> fagsakId.trim()
        Fagsystem.DAGPENGER -> UUID.fromString(fagsakId.trim()).toString()
        null -> null
    }
