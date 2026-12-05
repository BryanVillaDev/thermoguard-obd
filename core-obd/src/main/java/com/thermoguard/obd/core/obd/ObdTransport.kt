package com.thermoguard.obd.core.obd

import java.io.IOException

/**
 * Canal de bytes crudo hacia un adaptador ELM327. Bluetooth real y simulador lo implementan.
 * Toda la logica de comandos, prompt '>' y errores vive en [Elm327Client].
 */
interface ObdTransport {
    val isSimulated: Boolean

    /** Abre el canal. Lanza IOException si falla. */
    @Throws(IOException::class)
    suspend fun open()

    @Throws(IOException::class)
    suspend fun write(data: ByteArray)

    /**
     * Devuelve los bytes que lleguen dentro de [timeoutMs], o un arreglo vacio si no llega nada.
     * Lanza IOException si el canal se cayo (desconexion fisica).
     */
    @Throws(IOException::class)
    suspend fun read(timeoutMs: Long): ByteArray

    fun close()
}
