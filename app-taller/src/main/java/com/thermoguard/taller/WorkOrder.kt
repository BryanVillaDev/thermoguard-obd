package com.thermoguard.taller

import com.thermoguard.obd.core.obd.FreezeFrame
import com.thermoguard.obd.core.obd.FreezeFrameValue
import com.thermoguard.obd.core.obd.Monitor
import com.thermoguard.obd.core.obd.MonitorTest
import com.thermoguard.obd.core.obd.Readiness
import com.thermoguard.obd.core.obd.ScanResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Orden de trabajo: datos de recepcion mas el escaneo previo y el posterior. */
data class WorkOrder(
    val id: String,
    val createdAt: Long,
    val number: String,
    val technician: String,
    val complaint: String,
    val odometerKm: String,
    val plate: String,
    val vin: String = "",
    val before: ScanResult? = null,
    val after: ScanResult? = null,
)

/** Una orden = un JSON en el almacenamiento interno de la app. Nada sale del telefono. */
class OrderStore(private val dir: File) {

    init { dir.mkdirs() }

    fun all(): List<WorkOrder> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { fromJson(JSONObject(it.readText())) }.getOrNull() }
        .sortedByDescending { it.createdAt }

    fun save(o: WorkOrder) {
        // Escritura atomica: un cierre a mitad no deja la orden corrupta.
        val tmp = File(dir, "${o.id}.tmp")
        tmp.writeText(toJson(o).toString())
        tmp.renameTo(File(dir, "${o.id}.json"))
    }

    fun delete(id: String) { File(dir, "$id.json").delete() }

    companion object {
        fun toJson(o: WorkOrder): JSONObject = JSONObject()
            .put("v", 1)
            .put("id", o.id).put("createdAt", o.createdAt).put("number", o.number)
            .put("technician", o.technician).put("complaint", o.complaint)
            .put("odometerKm", o.odometerKm).put("plate", o.plate).put("vin", o.vin)
            .putOpt("before", o.before?.let(::scanJson))
            .putOpt("after", o.after?.let(::scanJson))

        fun fromJson(j: JSONObject) = WorkOrder(
            id = j.getString("id"),
            createdAt = j.getLong("createdAt"),
            number = j.optString("number"),
            technician = j.optString("technician"),
            complaint = j.optString("complaint"),
            odometerKm = j.optString("odometerKm"),
            plate = j.optString("plate"),
            vin = j.optString("vin"),
            before = j.optJSONObject("before")?.let(::scanFrom),
            after = j.optJSONObject("after")?.let(::scanFrom),
        )

        private fun strings(l: List<String>) = JSONArray(l)
        private fun JSONArray.strings() = List(length()) { getString(it) }
        private fun JSONObject.optStr(k: String): String? = if (isNull(k) || !has(k)) null else getString(k)

        private fun scanJson(s: ScanResult): JSONObject = JSONObject()
            .put("at", s.at)
            .putOpt("protocol", s.protocol).putOpt("adapter", s.adapter)
            .putOpt("vin", s.vin).putOpt("ecuName", s.ecuName)
            .putOpt("readiness", s.readiness?.let { r ->
                JSONObject().put("milOn", r.milOn).put("dtcCount", r.dtcCount)
                    .put("compressionIgnition", r.compressionIgnition)
                    .put("monitors", JSONArray(r.monitors.map { JSONObject().put("name", it.name).put("complete", it.complete) }))
            })
            .put("stored", strings(s.stored)).put("pending", strings(s.pending))
            .putOpt("permanent", s.permanent?.let(::strings))
            .putOpt("freezeFrame", s.freezeFrame?.let { f ->
                JSONObject().putOpt("dtc", f.dtc)
                    .put("values", JSONArray(f.values.map { JSONObject().put("pid", it.pid).put("name", it.name).put("value", it.value) }))
            })
            .putOpt("mode06", s.mode06?.let { l ->
                JSONArray(l.map {
                    JSONObject().put("mid", it.mid).put("tid", it.tid).put("uasid", it.uasid)
                        .put("value", it.value).put("min", it.min).put("max", it.max)
                })
            })
            .put("notes", strings(s.notes))

        private fun scanFrom(j: JSONObject): ScanResult = ScanResult(
            at = j.getLong("at"),
            protocol = j.optStr("protocol"),
            adapter = j.optStr("adapter"),
            vin = j.optStr("vin"),
            ecuName = j.optStr("ecuName"),
            readiness = j.optJSONObject("readiness")?.let { r ->
                val m = r.getJSONArray("monitors")
                Readiness(r.getBoolean("milOn"), r.getInt("dtcCount"), r.getBoolean("compressionIgnition"),
                    List(m.length()) { m.getJSONObject(it).let { o -> Monitor(o.getString("name"), o.getBoolean("complete")) } })
            },
            stored = j.getJSONArray("stored").strings(),
            pending = j.getJSONArray("pending").strings(),
            permanent = j.optJSONArray("permanent")?.strings(),
            freezeFrame = j.optJSONObject("freezeFrame")?.let { f ->
                val v = f.getJSONArray("values")
                FreezeFrame(f.optStr("dtc"), List(v.length()) {
                    v.getJSONObject(it).let { o -> FreezeFrameValue(o.getInt("pid"), o.getString("name"), o.getString("value")) }
                })
            },
            mode06 = j.optJSONArray("mode06")?.let { a ->
                List(a.length()) {
                    a.getJSONObject(it).let { o ->
                        MonitorTest(o.getInt("mid"), o.getInt("tid"), o.getInt("uasid"), o.getInt("value"), o.getInt("min"), o.getInt("max"))
                    }
                }
            },
            notes = j.getJSONArray("notes").strings(),
        )
    }
}
