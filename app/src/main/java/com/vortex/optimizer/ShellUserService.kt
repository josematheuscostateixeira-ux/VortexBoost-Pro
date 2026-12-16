package com.vortex.optimizer

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

class ShellUserService() : IShellService.Stub() {

    constructor(context: Context) : this()

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String): String {
        return try {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use {
                it.readText()
            }
            val code = process.waitFor()
            if (output.isBlank()) "OK (código $code)" else output.trim()
        } catch (e: Throwable) {
            "ERRO: ${e.message}"
        }
    }
}
