package com.pixelgig.pixkey.data.repository

import com.pixelgig.pixkey.data.db.entity.FavoriteEntity
import com.pixelgig.pixkey.data.model.FavoriteType

interface FavoriteAdapter<T> {
    val type: FavoriteType

    fun buildRefKey(target: T): String

    fun buildFavoriteEntity(
        target: T,
        existing: FavoriteEntity? = null,
        now: Long = System.currentTimeMillis()
    ): FavoriteEntity
}
