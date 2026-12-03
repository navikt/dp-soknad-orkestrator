package no.nav.dagpenger.soknad.orkestrator.opplysning

import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadTabell
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.json.json
import java.time.OffsetDateTime
import java.util.UUID

object SaksbehandlerBarnTabell : LongIdTable("saksbehandler_barn") {
    val søknadId: Column<UUID> = javaUUID("soknad_id").references(SøknadTabell.søknadId)
    val barn: Column<String> = json<String>("barn", { it }, { it })
    val endretAv: Column<String> = text("endret_av")
    val opprettet: Column<OffsetDateTime> = timestampWithTimeZone("opprettet")
}
