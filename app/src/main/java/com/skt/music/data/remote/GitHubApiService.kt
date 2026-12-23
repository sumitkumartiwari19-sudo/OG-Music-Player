package com.skt.music.data.remote

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Headers

@JsonClass(generateAdapter = true)
data class GitHubReleaseAsset(
    @Json(name = "name") val name: String? = null,
    @Json(name = "browser_download_url") val browserDownloadUrl: String? = null,
    @Json(name = "size") val size: Long? = null
)

@JsonClass(generateAdapter = true)
data class GitHubReleaseResponse(
    @Json(name = "tag_name") val tagName: String? = null,
    @Json(name = "name") val name: String? = null,
    @Json(name = "body") val body: String? = null,
    @Json(name = "html_url") val htmlUrl: String? = null,
    @Json(name = "published_at") val publishedAt: String? = null,
    @Json(name = "assets") val assets: List<GitHubReleaseAsset>? = null
)

interface GitHubApiService {
    @Headers(
        "Accept: application/vnd.github+json",
        "User-Agent: OG-Music-Player-Android"
    )
    @GET("repos/sumitkumartiwari19-sudo/OG-Music-Player/releases/latest")
    suspend fun getLatestRelease(): GitHubReleaseResponse
}
