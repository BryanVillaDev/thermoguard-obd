package com.thermoguard.obd.data

import androidx.sqlite.db.SupportSQLiteDatabase
import com.thermoguard.obd.data.database.SampleEntity
import com.thermoguard.obd.data.database.ThermoGuardDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/**
 * Migracion 7 a 8 en JVM: se graba el SQL que ejecuta y se contrasta con los campos de SampleEntity.
 * Solo agrega columnas (el historial queda intacto, con null) y cada campo nuevo tiene su columna con el tipo de Room.
 */
class MigrationTest {

    private fun record(): Pair<SupportSQLiteDatabase, MutableList<String>> {
        val sql = mutableListOf<String>()
        val db = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SupportSQLiteDatabase::class.java)) { _, m, args ->
            if (m.name == "execSQL") sql += args!![0] as String else error("La migración 7 a 8 no debe llamar ${m.name}")
            null
        } as SupportSQLiteDatabase
        return db to sql
    }

    @Test fun migration7to8OnlyAddsTheNewSampleColumns() {
        val (db, sql) = record()
        ThermoGuardDatabase.MIGRATION_7_8.migrate(db)
        assertEquals(7, ThermoGuardDatabase.MIGRATION_7_8.startVersion)
        assertEquals(8, ThermoGuardDatabase.MIGRATION_7_8.endVersion)
        sql.forEach { assertTrue(it, it.startsWith("ALTER TABLE samples ADD COLUMN ")) }

        val added = sql.associate { it.removePrefix("ALTER TABLE samples ADD COLUMN ").split(' ').let { (n, t) -> n to t } }
        val expected = mapOf(
            "fanDutyRawHex" to "TEXT", "fanDutyAgeMs" to "INTEGER", "acState" to "INTEGER", "acStateRawHex" to "TEXT",
            "genVPcm" to "REAL", "genFcPct" to "REAL", "correlationEventId" to "INTEGER",
        )
        assertEquals(expected, added)

        // Cada columna nueva existe en la entidad, con el tipo que Room le asigna, y es opcional (null en filas viejas).
        val fields = SampleEntity::class.java.declaredFields.associateBy { it.name }
        for ((name, type) in added) {
            val f = fields[name] ?: error("SampleEntity no tiene $name")
            val roomType = when (f.type) {
                java.lang.String::class.java -> "TEXT"
                java.lang.Long::class.java, java.lang.Integer::class.java -> "INTEGER"
                java.lang.Double::class.java -> "REAL"
                else -> error("$name con tipo no anulable ${f.type}")
            }
            assertEquals(name, roomType, type)
        }
    }

    /** 8 a 9: solo agrega la trama y la antiguedad de GEN_V, GEN_FC y AC_STATE; el historial queda intacto. */
    @Test fun migration8to9OnlyAddsTheNewSampleColumns() {
        val (db, sql) = record()
        ThermoGuardDatabase.MIGRATION_8_9.migrate(db)
        assertEquals(8, ThermoGuardDatabase.MIGRATION_8_9.startVersion)
        assertEquals(9, ThermoGuardDatabase.MIGRATION_8_9.endVersion)
        sql.forEach { assertTrue(it, it.startsWith("ALTER TABLE samples ADD COLUMN ")) }
        val added = sql.associate { it.removePrefix("ALTER TABLE samples ADD COLUMN ").split(' ').let { (n, t) -> n to t } }
        assertEquals(
            mapOf("genVRawHex" to "TEXT", "genVAgeMs" to "INTEGER", "genFcRawHex" to "TEXT", "genFcAgeMs" to "INTEGER", "acStateAgeMs" to "INTEGER"),
            added,
        )
        val fields = SampleEntity::class.java.declaredFields.associateBy { it.name }
        for (name in added.keys) assertTrue("SampleEntity no tiene $name", name in fields)
    }

    /** 9 a 10: solo agrega columnas; cada una existe en SampleEntity con el tipo que Room le da. */
    @Test fun migration9to10OnlyAddsTheNewSampleColumns() {
        val (db, sql) = record()
        ThermoGuardDatabase.MIGRATION_9_10.migrate(db)
        assertEquals(9, ThermoGuardDatabase.MIGRATION_9_10.startVersion)
        assertEquals(10, ThermoGuardDatabase.MIGRATION_9_10.endVersion)
        sql.forEach { assertTrue(it, it.startsWith("ALTER TABLE samples ADD COLUMN ")) }
        val added = sql.associate { it.removePrefix("ALTER TABLE samples ADD COLUMN ").split(' ').let { (n, t) -> n to t } }
        assertEquals(23, added.size)
        assertTrue("markNote" in added && "burstEventId" in added && "distanceObdKm" in added)
        val fields = SampleEntity::class.java.declaredFields.associateBy { it.name }
        for ((name, type) in added) {
            val f = fields[name] ?: error("SampleEntity no tiene $name")
            val roomType = when (f.type) {
                java.lang.String::class.java -> "TEXT"
                java.lang.Long::class.java, java.lang.Integer::class.java -> "INTEGER"
                java.lang.Double::class.java -> "REAL"
                else -> error("$name con tipo no anulable ${f.type}")
            }
            assertEquals(name, roomType, type)
        }
    }
}
