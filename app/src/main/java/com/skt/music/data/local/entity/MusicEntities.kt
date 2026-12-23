package com.skt.music.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.compose.runtime.Immutable

@Immutable
@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val filePath: String,
    val albumArtUri: String?,
    val dateAdded: Long,
    val trackNumber: Int,
    val lyricText: String? = null,
    val genre: String? = null,
    val year: Int = 0
)

@Immutable
@Entity(tableName = "albums")
data class AlbumEntity(
    @PrimaryKey val id: String,
    val albumName: String,
    val artist: String,
    val albumArtUri: String?,
    val songCount: Int
)

@Immutable
@Entity(tableName = "artists")
data class ArtistEntity(
    @PrimaryKey val id: String,
    val artistName: String,
    val albumCount: Int,
    val songCount: Int
)

@Immutable
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val playlistId: Long = 0,
    val playlistName: String,
    val createdAt: Long = System.currentTimeMillis(),
    val coverUri: String? = null,
    val animatedCoverUri: String? = null,
    val pinned: Boolean = false,
    val pinOrder: Int = 0
)

@Immutable
@Entity(tableName = "playlist_songs", primaryKeys = ["playlistId", "songId"])
data class PlaylistSongEntity(
    val playlistId: Long,
    val songId: String,
    val position: Int
)

@Immutable
@Entity(tableName = "favorites")
data class FavoriteEntity(
    @PrimaryKey val songId: String,
    val dateAdded: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "recently_played")
data class RecentlyPlayedEntity(
    @PrimaryKey val songId: String,
    val playedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "recycle_bin")
data class RecycleBinEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val filePath: String,
    val albumArtUri: String?,
    val dateAdded: Long,
    val trackNumber: Int,
    val lyricText: String? = null,
    val deletedAt: Long = System.currentTimeMillis()
) {
    fun toSong(): SongEntity {
        return SongEntity(
            id = id,
            title = title,
            artist = artist,
            album = album,
            duration = duration,
            filePath = filePath,
            albumArtUri = albumArtUri,
            dateAdded = dateAdded,
            trackNumber = trackNumber,
            lyricText = lyricText
        )
    }
}

fun SongEntity.toRecycleBin(): RecycleBinEntity {
    return RecycleBinEntity(
        id = id,
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        filePath = filePath,
        albumArtUri = albumArtUri,
        dateAdded = dateAdded,
        trackNumber = trackNumber,
        lyricText = lyricText,
        deletedAt = System.currentTimeMillis()
    )
}

@Immutable
data class SelectedFolder(
    val uri: String,
    val name: String,
    val path: String
)

