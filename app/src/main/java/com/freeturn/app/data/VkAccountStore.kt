package com.freeturn.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Web-сессия аккаунта VK для авторизованного входа в звонок (VK закрыл анонимный,
 * ошибка 9005 / ANON_BLOCKED). Хранится отдельно от профилей: в `datastore/`, который
 * исключён из облачного бэкапа и переноса (backup_rules / data_extraction_rules), и не
 * попадает ни в экспорт настроек, ни в ссылки "Поделиться", ни в лог.
 */
private val Context.vkAccountStore: DataStore<Preferences> by preferencesDataStore(
    name = "vk_account",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

data class VkAccount(
    /** Готовый Cookie-заголовок: "remixsid=...; p=...". */
    val cookie: String,
    val savedAtMillis: Long,
)

class VkAccountStore(context: Context) {
    private val store = context.applicationContext.vkAccountStore

    val accountFlow: Flow<VkAccount?> = store.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs ->
            prefs[COOKIE]?.takeIf { it.isNotBlank() }?.let {
                VkAccount(cookie = it, savedAtMillis = prefs[SAVED_AT] ?: 0L)
            }
        }

    suspend fun cookie(): String? = accountFlow.first()?.cookie

    suspend fun save(cookie: String) {
        store.edit {
            it[COOKIE] = cookie
            it[SAVED_AT] = System.currentTimeMillis()
        }
    }

    suspend fun clear() {
        store.edit { it.clear() }
    }

    companion object {
        private val COOKIE = stringPreferencesKey("cookie")
        private val SAVED_AT = longPreferencesKey("saved_at")

        /**
         * Пара кук залогиненной сессии из строк `CookieManager.getCookie`:
         * [siteCookies] - для https://vk.ru/ (remixsid), [loginCookies] - для
         * https://login.vk.ru/ (p). Нет любой из двух - вход ещё не завершён.
         */
        fun buildCookieHeader(siteCookies: String?, loginCookies: String?): String? {
            val remixsid = cookieValue(siteCookies, "remixsid") ?: return null
            val p = cookieValue(loginCookies, "p") ?: return null
            if (listOf(remixsid, p).any { v -> v.any { it == ';' || it == '\r' || it == '\n' } }) return null
            return "remixsid=$remixsid; p=$p"
        }

        internal fun cookieValue(header: String?, name: String): String? =
            header?.split(';')
                ?.map { it.trim() }
                ?.firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
                ?.takeIf { it.isNotBlank() && it != "DELETED" }
    }
}
