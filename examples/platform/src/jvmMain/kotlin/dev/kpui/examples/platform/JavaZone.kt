package dev.kpui.examples.platform

import java.text.DecimalFormatSymbols
import java.util.TimeZone

actual typealias Zone = TimeZone

actual val Zone.name: String get() = id

actual fun zoneNamed(name: String): Zone = TimeZone.getTimeZone(name)

actual val systemZone: Zone get() = TimeZone.getDefault()

actual val zoneNames: List<String> get() = TimeZone.getAvailableIDs().asList()

actual val systemNumberSigns: NumberSigns
    get() = DecimalFormatSymbols.getInstance().let { NumberSigns(it.decimalSeparator, it.groupingSeparator) }
