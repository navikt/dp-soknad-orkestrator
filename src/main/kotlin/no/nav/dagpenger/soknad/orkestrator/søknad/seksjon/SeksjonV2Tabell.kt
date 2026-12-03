package no.nav.dagpenger.soknad.orkestrator.søknad.seksjon

import no.nav.dagpenger.soknad.orkestrator.config.objectMapper
import no.nav.dagpenger.soknad.orkestrator.søknad.db.SøknadTabell
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.dao.id.IntIdTable
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.datetime
import org.jetbrains.exposed.v1.json.json
import java.time.LocalDateTime
import java.util.UUID

object SeksjonV2Tabell : IntIdTable("seksjon_v2") {
    val seksjonId: Column<String> = text("seksjon_id")
    val søknadId: Column<UUID> = javaUUID("soknad_id").references(SøknadTabell.søknadId)
    val seksjonsvar: Column<String> = json("seksjonsvar", { serializeSøknadData(it) }, { it })
    val dokumentasjonskrav: Column<String?> = json("dokumentasjonskrav", { serializeSøknadData(it) }, { it }).nullable()
    val pdfGunnlag: Column<String> = json("pdf_grunnlag", { serializeSøknadData(it) }, { it })
    val opprettet: Column<LocalDateTime> = datetime("opprettet")
    val oppdatert: Column<LocalDateTime?> = datetime("oppdatert").nullable()
}

private fun serializeSøknadData(søknadData: String): String = objectMapper.writeValueAsString(søknadData)
