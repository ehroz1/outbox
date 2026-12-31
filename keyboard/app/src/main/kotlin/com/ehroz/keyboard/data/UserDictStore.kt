package com.ehroz.keyboard.data

import android.content.Context
import android.util.AtomicFile
import com.ehroz.keyboard.core.dict.UserDictionary
import java.io.File

/**
 * Хранилище личного словаря в TSV через AtomicFile.
 * Все вызовы должны выполняться на фоновом потоке (kbd-io / IO).
 */
class UserDictStore(context: Context) {
    private val file = AtomicFile(File(context.applicationContext.filesDir, "userdict.tsv"))

    fun loadInto(dict: UserDictionary): Int {
        return try {
            if (!file.baseFile.exists()) return 0
            val bytes = file.readFully()
            val text = String(bytes, Charsets.UTF_8)
            val count = dict.fromTsv(text)
            dict.markClean()
            count
        } catch (_: Throwable) {
            0
        }
    }

    fun saveIfDirty(dict: UserDictionary): Boolean {
        if (!dict.dirty) return false
        return save(dict)
    }

    fun save(dict: UserDictionary): Boolean {
        val text = dict.toTsv()
        val bytes = text.toByteArray(Charsets.UTF_8)
        var fos = try {
            file.startWrite()
        } catch (_: Throwable) {
            return false
        }
        return try {
            fos.write(bytes)
            fos.flush()
            file.finishWrite(fos)
            dict.markClean()
            true
        } catch (_: Throwable) {
            file.failWrite(fos)
            false
        }
    }
}
