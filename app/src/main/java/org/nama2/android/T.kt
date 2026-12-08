package org.nama2.android

import android.content.Context
import androidx.annotation.StringRes

/**
 * Testi dell'interfaccia: un solo punto d'accesso alle risorse `strings.xml` anche fuori da Compose (controller, motore, messaggi).
 * La lingua base è l'inglese (`values/`), l'italiano sta in `values-it/`. Android sceglie in base alla lingua del telefono o a quella
 * impostata per l'app (Impostazioni › App › NAM A2 on Android › Lingua).
 *
 * Nei test sul PC il contesto manca: [s] restituisce allora il nome della risorsa (più gli argomenti), così i test confrontano
 * il nome e non una lingua.
 */
object T {
    @Volatile private var app: Context? = null

    /** Da chiamare una volta, all'avvio del processo ([NamApplication]). */
    fun init(context: Context) { app = context.applicationContext }

    fun s(@StringRes id: Int, vararg args: Any?): String {
        val c = app ?: return nameOf(id) + if (args.isEmpty()) "" else args.joinToString(prefix = "(", postfix = ")")
        return if (args.isEmpty()) c.getString(id) else c.getString(id, *args)
    }

    private fun nameOf(id: Int): String = try {
        R.string::class.java.fields.firstOrNull { it.type == Int::class.javaPrimitiveType && it.getInt(null) == id }?.name ?: "string#$id"
    } catch (_: Throwable) { "string#$id" }
}
