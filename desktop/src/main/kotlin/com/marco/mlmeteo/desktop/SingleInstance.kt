package com.marco.mlmeteo.desktop

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Una sola finestra di MLMeteo: il primo avvio ascolta su una porta locale (solo questo computer),
 * i successivi gli chiedono di mostrarsi e si chiudono.
 */
object SingleInstance {
    private const val PORT = 47629
    private const val MSG = "MLMETEO-SHOW"
    private const val OK = "OK"
    private var server: ServerSocket? = null

    /**
     * @return true se questa è l'unica istanza e può continuare; false se ne esiste già una
     * (che è stata avvisata): in quel caso bisogna uscire subito.
     */
    fun claim(onShow: () -> Unit): Boolean {
        val lo = InetAddress.getByName("127.0.0.1")
        try {
            val s = ServerSocket(PORT, 8, lo)
            server = s
            Thread({
                while (!s.isClosed) {
                    try {
                        s.accept().use { c ->
                            c.soTimeout = 2000
                            val line = c.getInputStream().bufferedReader().readLine()
                            if (line == MSG) {
                                c.getOutputStream().apply { write("$OK\n".toByteArray()); flush() }
                                onShow()
                            }
                        }
                    } catch (e: Exception) { /* connessione sbagliata: ignorata */ }
                }
            }, "single-instance").apply { isDaemon = true; start() }
            return true
        } catch (e: Exception) {
            // porta occupata: c'è già un MLMeteo? Se risponde, gli chiedo di mostrarsi
            return try {
                Socket(lo, PORT).use { c ->
                    c.soTimeout = 2000
                    c.getOutputStream().apply { write("$MSG\n".toByteArray()); flush() }
                    val reply = c.getInputStream().bufferedReader().readLine()
                    reply != OK // risposta strana (altro programma sulla porta): avvio normale
                }
            } catch (e2: Exception) { true }
        }
    }
}
