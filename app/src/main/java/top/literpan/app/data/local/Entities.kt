package top.literpan.app.data.local

import androidx.room.Entity
import androidx.room.Index

/**
 * 网盘账号。凭证不在此表，存放在加密的 Keystore 存储中（见 CredentialStore）。
 */
@Entity(tableName = "accounts", primaryKeys = ["id"])
data class AccountEntity(
    val id: String,
    val name: String,
    val driverType: String = DRIVER_115,
    val nickname: String? = null,
    val vipName: String? = null,
    val usedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val isDefault: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val DRIVER_115 = "115_open"
    }
}

/**
 * 目录列表条目 —— 持久化数据，不是缓存。默认无限期有效，只有用户点刷新才更新。
 * 主键含 accountId + parentId + itemId，保证同一目录下条目唯一。
 */
@Entity(
    tableName = "dir_entries",
    primaryKeys = ["accountId", "parentId", "itemId"],
    indices = [Index("accountId", "parentId")]
)
data class DirEntryEntity(
    val accountId: String,
    val parentId: String,
    val itemId: String,
    val name: String,
    val isDir: Boolean,
    val size: Long = 0L,
    val pickCode: String? = null,
    val sha1: String? = null,
    val thumb: String? = null,
    val modifiedAt: Long = 0L,
    val sortIndex: Int = 0,
)

/**
 * 目录元信息。dirty 为 true 表示写操作后需要重新拉取。
 */
@Entity(tableName = "dir_meta", primaryKeys = ["accountId", "parentId"])
data class DirMetaEntity(
    val accountId: String,
    val parentId: String,
    val parentName: String = "",
    val fetchedAt: Long = 0L,
    val dirty: Boolean = false,
    val itemCount: Int = 0,
)

/**
 * 影视库。一个库绑定一个账号 + 一个网盘目录。
 */
@Entity(tableName = "libraries", primaryKeys = ["id"])
data class LibraryEntity(
    val id: String,
    val name: String,
    val accountId: String,
    val remoteRootId: String,
    val coverPath: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * 影视库条目。NFO 与海报存为本地文件，这里只存路径与解析后的字段。
 */
@Entity(
    tableName = "media_entries",
    primaryKeys = ["id"],
    indices = [Index("libraryId"), Index(value = ["libraryId", "remoteFileId"], unique = true)]
)
data class MediaEntryEntity(
    val id: String,
    val libraryId: String,
    val accountId: String,
    val remoteFileId: String,
    val remoteParentId: String,
    val remoteFileName: String,
    val remoteSize: Long = 0L,
    val remotePath: String = "",
    val ext: String = "",
    val pickCode: String? = null,
    val mediaType: String = MEDIA_UNKNOWN,
    val season: Int? = null,
    val episode: Int? = null,
    val metaState: String = META_NONE,
    val nfoLocalPath: String? = null,
    val posterLocalPath: String? = null,
    /** 背景图（fanart.jpg），详情页/大图展示用 */
    val fanartLocalPath: String? = null,
    /** 缩略图（thumb.jpg），列表小图用 */
    val thumbLocalPath: String? = null,
    /**
     * 已同步的刮削附件在网盘上的 fileId。
     * 刷新时与网盘当前 fileId 比对，不同才重新下载 —— 避免每次都全量重下。
     */
    val nfoRemoteId: String? = null,
    val posterRemoteId: String? = null,
    val fanartRemoteId: String? = null,
    val thumbRemoteId: String? = null,
    val title: String = "",
    val year: Int? = null,
    val plot: String = "",
    val actorsJson: String = "[]",
    /** NFO 额外字段（原名/评分/时长/导演/类型/发行日期等），JSON 存 */
    val metaJson: String = "{}",
    val tmdbId: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val lastVerifiedAt: Long = 0L,
    val stale: Boolean = false,
    val playProgress: Long = 0L,
) {
    companion object {
        const val MEDIA_UNKNOWN = "unknown"
        const val MEDIA_MOVIE = "movie"
        const val MEDIA_TV = "tv"
        const val META_NONE = "none"
        const val META_NFO = "nfo"
    }
}
