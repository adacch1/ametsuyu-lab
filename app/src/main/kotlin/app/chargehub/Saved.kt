package app.chargehub

import android.content.Context
import android.content.SharedPreferences
import app.chargehub.anker.ankerModel

/** A device that the owner added. [name] is the advertised name. */
data class Saved(val address: String, val kind: Kind, val name: String, val model: Model?)

val Context.hubPrefs: SharedPreferences get() = getSharedPreferences("hub", Context.MODE_PRIVATE)

/** The devices that the owner added. */
fun SharedPreferences.saved(): List<Saved> = getStringSet("devices", emptySet())!!.mapNotNull { entry ->
    val part = entry.split('\t').takeIf { it.size >= 3 } ?: return@mapNotNull null
    val kind = Kind.entries.find { it.name == part[1] } ?: return@mapNotNull null
    val model = part.getOrNull(3)?.let { name -> Model.entries.find { it.name == name } }
    // Version 0.1 saved no model, and its only Xiaomi device was the cable. Up to version 0.5.1, an Anker device got its model from its first readings.
    Saved(part[0], kind, part[2], model ?: if (kind == Kind.XIAOMI) Model.CUK_CABLE else ankerModel(null, part[2]))
}.sortedBy { it.address }

/** The name from the owner, the short name of the product, or the advertised name. */
fun SharedPreferences.nameOf(address: String): String {
    getString("nick:$address", null)?.takeIf { it.isNotEmpty() }?.let { return it }
    val device = saved().find { it.address == address }
    return device?.model?.short ?: device?.name ?: address
}

/** The saved devices as the screens show them without a connection. A [Hub] would connect to all of them. */
fun SharedPreferences.savedDevices(): List<DeviceUi> = saved().map {
    val token = it.kind != Kind.XIAOMI || contains("sealed:${it.address}") || contains("token:${it.address}")
    DeviceUi(it.address, nameOf(it.address), it.kind, it.model, if (token) Link.WAITING else Link.NEEDS_TOKEN)
}
