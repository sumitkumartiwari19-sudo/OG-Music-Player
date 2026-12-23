package com.skt.music.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Query

@JsonClass(generateAdapter = true)
data class NetEaseSearchResponse(
    @Json(name = "result") val result: NetEaseSearchResult?
)

@JsonClass(generateAdapter = true)
data class NetEaseSearchResult(
    @Json(name = "songs") val songs: List<NetEaseSong>?
)

@JsonClass(generateAdapter = true)
data class NetEaseSong(
    @Json(name = "id") val id: Long,
    @Json(name = "name") val name: String?,
    @Json(name = "artists") val artists: List<NetEaseArtist>?,
    @Json(name = "duration") val duration: Long? = null,
    @Json(name = "dt") val dt: Long? = null
)

@JsonClass(generateAdapter = true)
data class NetEaseArtist(
    @Json(name = "name") val name: String?
)

@JsonClass(generateAdapter = true)
data class NetEaseLyricResponse(
    @Json(name = "lrc") val lrc: NetEaseLrc?,
    @Json(name = "klyric") val klyric: NetEaseLrc? = null,
    @Json(name = "tlyric") val tlyric: NetEaseLrc? = null,
    @Json(name = "yrc") val yrc: NetEaseLrc? = null
)

@JsonClass(generateAdapter = true)
data class NetEaseLrc(
    @Json(name = "lyric") val lyric: String?
)

interface NetEaseService {
    @GET("api/search/get/web")
    suspend fun searchSongs(
        @Query("s") query: String,
        @Query("type") type: Int = 1
    ): NetEaseSearchResponse

    @GET("api/song/lyric")
    suspend fun getLyrics(
        @Query("id") id: Long,
        @Query("lv") lv: Int = 1,
        @Query("kv") kv: Int = 1,
        @Query("tv") tv: Int = -1,
        @Query("yv") yv: Int = 1
    ): NetEaseLyricResponse
}
