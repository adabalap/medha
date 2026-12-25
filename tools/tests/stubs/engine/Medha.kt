package com.adabala.medha
object SystemInfo { fun estimateTokens(text: String): Int = if (text.isEmpty()) 0 else maxOf(1, text.length / 4); fun record(a: Int, b: Int, c: Long) {} }
