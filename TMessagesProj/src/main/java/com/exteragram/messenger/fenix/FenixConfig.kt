/*
 * This is the source code of FenixGram for Android.
 *
 * Based on exteraGram (https://github.com/exteraSquad/exteraGram).
 * Licensed under the GNU GPL v. 3 or later.
 */

package com.exteragram.messenger.fenix

import android.content.SharedPreferences
import com.exteragram.messenger.backup.PreferencesUtils
import kotlin.reflect.KProperty

object FenixConfig {

    private const val FENIX_CONFIG_NAME = "fenixconfig"
    @JvmField
    val fenixPreferences: SharedPreferences = PreferencesUtils.getPreferences(FENIX_CONFIG_NAME)
    private val fenixEditor: SharedPreferences.Editor = fenixPreferences.edit()

    private val fenixDelegates = mutableListOf<FenixPref<*>>()

    private abstract class FenixPref<T>(protected val defaultValue: T) {
        @Volatile
        protected var cache: T? = null

        @Volatile
        private var loaded = false
        lateinit var key: String

        operator fun provideDelegate(thisRef: Any?, property: KProperty<*>): FenixPref<T> {
            key = property.name
            fenixDelegates.add(this)
            return this
        }

        @Suppress("UNCHECKED_CAST")
        operator fun getValue(thisRef: Any?, property: KProperty<*>): T {
            if (!loaded) {
                cache = fetch(key, defaultValue)
                loaded = true
            }
            return cache as T
        }

        operator fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            if (loaded && cache == value) return
            cache = value
            loaded = true
            save(key, value)
        }

        fun invalidate() {
            loaded = false
            cache = null
        }

        abstract fun fetch(key: String, default: T): T
        abstract fun save(key: String, value: T)
    }

    private class FenixBoolPref(def: Boolean) : FenixPref<Boolean>(def) {
        override fun fetch(key: String, default: Boolean): Boolean = fenixPreferences.getBoolean(key, default)
        override fun save(key: String, value: Boolean) = fenixEditor.putBoolean(key, value).apply()
    }

    private class FenixIntPref(def: Int) : FenixPref<Int>(def) {
        override fun fetch(key: String, default: Int): Int = fenixPreferences.getInt(key, default)
        override fun save(key: String, value: Int) = fenixEditor.putInt(key, value).apply()
    }

    private class FenixStringSetPref(def: Set<String>) : FenixPref<Set<String>>(def) {
        override fun fetch(key: String, default: Set<String>): Set<String> {
            val raw = fenixPreferences.getStringSet(key, default)
            return if (raw.isNullOrEmpty()) emptySet() else HashSet(raw)
        }

        override fun save(key: String, value: Set<String>) {
            // Always allocate a fresh HashSet to avoid Android SharedPreferences.getStringSet mutation bug.
            fenixEditor.putStringSet(key, HashSet(value)).apply()
        }
    }

    // Privacy
    @JvmStatic
    var hidePhoneNumberInProfiles by FenixBoolPref(false)

    @JvmStatic
    var blurGalleryPhotos by FenixBoolPref(false)

    @JvmStatic
    var privacyExceptionIds by FenixStringSetPref(emptySet())

    @Volatile
    private var cachedExceptionLongs: Set<Long>? = null

    // Cleaning
    @JvmStatic
    var showContactCleanupButton by FenixBoolPref(false)

    @JvmStatic
    var showDeleteMyMessagesButton by FenixBoolPref(false)

    @JvmStatic
    var showReadAllButton by FenixBoolPref(false)

    // MD3 Expressive
    @JvmStatic
    var md3ExpressiveToolbar by FenixBoolPref(false)

    @JvmStatic
    var md3CompactToolbar by FenixBoolPref(false)

    @JvmStatic
    var md3ChipFolders by FenixBoolPref(false)

    @JvmStatic
    var md3AvatarShapes by FenixBoolPref(false)

    @JvmStatic
    var md3AvatarShapeType by FenixIntPref(0)

    @JvmStatic
    var md3AvatarShapesProfileOnly by FenixBoolPref(false)

    // Monochrome UI
    @JvmStatic
    var monochromeUi by FenixBoolPref(false)

    @JvmStatic
    var monochromeLinks by FenixBoolPref(true)

    @JvmStatic
    var monochromeButtons by FenixBoolPref(true)

    @JvmStatic
    var monochromeSecondaryText by FenixBoolPref(true)

    @JvmStatic
    var monochromeProfileBackground by FenixBoolPref(true)

    @JvmStatic
    var monochromeProfileAccent by FenixBoolPref(true)

    @JvmStatic
    var monochromeStoryRings by FenixBoolPref(true)

    @JvmStatic
    var monochromeOtherAccents by FenixBoolPref(true)

    @JvmStatic
    var monochromeCustomColorEnabled by FenixBoolPref(false)

    @JvmStatic
    var monochromeCustomColor by FenixIntPref(0xFF9E9E9E.toInt())

    // Branding
    @JvmStatic
    var restoreExteraNames by FenixBoolPref(false)

    @JvmStatic
    fun getPrivacyExceptionLongSet(): Set<Long> {
        cachedExceptionLongs?.let { return it }
        val raw = privacyExceptionIds
        val parsed = HashSet<Long>(raw.size)
        for (item in raw) {
            item.toLongOrNull()?.let { parsed.add(it) }
        }
        cachedExceptionLongs = parsed
        return parsed
    }

    @JvmStatic
    fun getPrivacyExceptionLongList(): ArrayList<Long> {
        return ArrayList(getPrivacyExceptionLongSet())
    }

    @JvmStatic
    fun setPrivacyExceptionLongList(ids: Collection<Long>) {
        val stringSet = HashSet<String>(ids.size)
        val longSet = HashSet<Long>(ids.size)
        for (id in ids) {
            stringSet.add(id.toString())
            longSet.add(id)
        }
        cachedExceptionLongs = longSet
        privacyExceptionIds = stringSet
    }

    @JvmStatic
    fun getPrivacyExceptionCount(): Int = getPrivacyExceptionLongSet().size

    @JvmStatic
    fun isPrivacyException(peerId: Long): Boolean {
        if (peerId == 0L) return false
        val set = getPrivacyExceptionLongSet()
        return set.contains(peerId) || set.contains(-peerId)
    }

    @JvmStatic
    fun shouldHidePhoneNumber(userId: Long): Boolean {
        return hidePhoneNumberInProfiles && !isPrivacyException(userId)
    }

    @JvmStatic
    fun reloadFenixConfig() {
        cachedExceptionLongs = null
        fenixDelegates.forEach { it.invalidate() }
    }
}
