package com.thunder.qs

/** Hidden / @SystemApi calls (SystemUI is exempt from the hidden API checks). Result: the return value, Unit for void methods, null = missing or failed. */
internal fun Any?.callHidden(name: String, vararg args: Any?): Any? {
    val target = this ?: return null
    return try {
        val m = target.javaClass.methods.firstOrNull { m ->
            m.name == name && m.parameterTypes.size == args.size && m.parameterTypes.withIndex().all { (i, t) ->
                val a = args[i]
                if (a == null) !t.isPrimitive else t.isInstance(a) || when (t) {
                    java.lang.Boolean.TYPE -> a is Boolean
                    java.lang.Integer.TYPE -> a is Int
                    java.lang.Float.TYPE -> a is Float
                    java.lang.Long.TYPE -> a is Long
                    else -> false
                }
            }
        } ?: return null
        m.isAccessible = true
        m.invoke(target, *args) ?: Unit // void calls give Unit, so null means "failed"
    } catch (_: Throwable) {
        null
    }
}
