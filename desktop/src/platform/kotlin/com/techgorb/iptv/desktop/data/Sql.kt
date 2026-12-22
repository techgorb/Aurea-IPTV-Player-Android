package com.techgorb.iptv.desktop.data

import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet

internal fun PreparedStatement.bind(vararg values: Any?): PreparedStatement {
    values.forEachIndexed { i, value ->
        when (value) {
            is Long -> setLong(i + 1, value)
            is Int -> setInt(i + 1, value)
            is Boolean -> setInt(i + 1, if (value) 1 else 0)
            else -> setString(i + 1, value?.toString())
        }
    }
    return this
}

internal fun Connection.run(sql: String, vararg values: Any?): Int = prepareStatement(sql).use { it.bind(*values).executeUpdate() }

internal fun <T> Connection.list(sql: String, vararg values: Any?, row: (ResultSet) -> T): List<T> =
    prepareStatement(sql).use { statement ->
        statement.bind(*values).executeQuery().use { rows -> buildList { while (rows.next()) add(row(rows)) } }
    }

internal fun Connection.number(sql: String, vararg values: Any?): Long = list(sql, *values) { it.getLong(1) }.firstOrNull() ?: 0L

/** All or nothing: an error puts everything back as it was. */
internal fun <T> Connection.transaction(work: Connection.() -> T): T {
    autoCommit = false
    try {
        return work().also { commit() }
    } catch (error: Throwable) {
        rollback()
        throw error
    } finally {
        autoCommit = true
    }
}
