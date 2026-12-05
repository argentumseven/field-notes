package org.fieldnotes.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** This installation is another Android profile (a work profile or a
 * GrapheneOS secondary user) on a phone whose main profile is already paired.
 * It has its own key, tunnel address and session. The server records the link
 * and reports it once, at activation; nothing about which profile is in use is
 * ever sent back. */
@Serializable data class CompanionProfile(val profile: String, val phone: String = "")

/** Reads the activation's optional `companion` field. Malformed details are
 * ignored rather than failing activation: they only label this installation
 * and choose its starting defaults. */
fun companionProfile(element: JsonElement?): CompanionProfile? {
    val fields = element as? JsonObject ?: return null
    fun string(key: String) = (fields[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
    val profile = string("profile") ?: return null
    val phone = string("phone").orEmpty()
    if (profile.isEmpty() || profile.length > 40 || phone.length > 120) return null
    if ((profile + phone).any { it.isISOControl() }) return null
    return CompanionProfile(profile, phone)
}

/** Starting point for a second profile on the same phone: periodic catch-up
 * checks only, no ongoing live connection, and reminders left to the main
 * profile so the same alert does not ring twice. Applied once, when this
 * installation becomes a companion; every later choice is the person's own. */
fun Preferences.forCompanion(): Preferences = copy(liveUpdates = false, backgroundSync = true, reminders = false)

/** Applies an activation's companion details to the cache. */
fun Cache.withCompanion(companion: CompanionProfile?): Cache = when {
    companion == null -> copy(companion = null)
    this.companion == null -> copy(companion = companion, preferences = preferences.forCompanion())
    else -> copy(companion = companion)
}

/** "Work profile"; a name that already ends in "profile" is kept as typed. */
val CompanionProfile.title: String get() = if (profile.endsWith("profile", ignoreCase = true)) profile else "$profile profile"

/** "Work profile on Pixel", or just "Work profile" when the phone is unnamed. */
val CompanionProfile.label: String get() = title + if (phone.isBlank()) "" else " on $phone"
