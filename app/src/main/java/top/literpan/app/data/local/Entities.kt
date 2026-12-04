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
    indices = [
        Index("libraryId"),
        Index(value = ["libraryId", "remoteFileId"], unique = true),
        // 「继续观看」列表按最近播放时间排序，需要索引
        Index("lastPlayedAt"),
    ]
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
    /** 原名（NFO originaltitle），与 title 不同时详情页展示 */
    val originalTitle: String = "",
    val year: Int? = null,
    val plot: String = "",
    /** 评分。用 REAL 存，才能按分数排序（原先是 JSON 里的字符串，排不了） */
    val rating: Double? = null,
    val runtimeMinutes: Int? = null,
    val director: String = "",
    /** 发行日期，保留 NFO 原始字符串（如 2020-01-18） */
    val premiered: String = "",
    val studio: String = "",
    /** 番号 / 编号（NFO num） */
    val num: String = "",
    val countryCode: String = "",
    val mpaa: String = "",
    val trailer: String = "",
    val seriesName: String = "",
    val setName: String = "",
    val tagline: String = "",
    val tmdbId: String? = null,
    /**
     * 遗留字段：NFO 演员与额外信息曾经以 JSON 形式存在这两列里。
     *
     * 已迁移到 [EntryActorEntity] / [EntryGenreEntity] / 上面的独立列。
     * **新代码不要再读写这两列**，只保留给旧数据回填使用。
     */
    val actorsJson: String = "[]",
    val metaJson: String = "{}",
    val addedAt: Long = System.currentTimeMillis(),
    val lastVerifiedAt: Long = 0L,
    val stale: Boolean = false,
    /**
     * 遗留字段：早期放播放进度的位置，语义不明且从未被写入过。
     *
     * 现在用 [playPositionMs] / [durationMs]。这一列**必须保留** ——
     * 数据库表里还有它，Entity 里删掉会导致 Room schema 校验失败直接崩溃。
     * 新代码不要读写。
     */
    val playProgress: Long = 0L,
    /**
     * 上次退出播放时停在的位置，单位**毫秒**。
     *
     * 用毫秒而不是秒 —— 秒级精度在长片里会累积偏差，
     * 而且 ExoPlayer 原生就是毫秒，转换是多余的风险。
     */
    val playPositionMs: Long = 0L,
    /** 视频总时长（毫秒）。进度条百分比和「是否看完」判断都要用 */
    val durationMs: Long = 0L,
    /** 上次播放时间。用于排序「最近观看」 */
    val lastPlayedAt: Long = 0L,
    /** 是否已看完。看完的不再提示「继续播放」 */
    val playedToEnd: Boolean = false,
) {
    companion object {
        const val MEDIA_UNKNOWN = "unknown"
        const val MEDIA_MOVIE = "movie"
        const val MEDIA_TV = "tv"
        const val META_NONE = "none"
        const val META_NFO = "nfo"
    }
}

/**
 * 条目与演员的关联。
 *
 * 之前演员塞在 MediaEntryEntity.actorsJson 里，导致：
 * - **无法按演员查作品**：只能把全库条目读进内存再过滤
 * - 无法建索引，条目越多越慢
 *
 * 现在拆成独立表，按 name 直接建索引，能走 SQL 查询。
 * 一个条目可以有多个演员，一个演员也可以关联多个条目。
 */
@Entity(
    tableName = "entry_actors",
    primaryKeys = ["entryId", "name"],
    indices = [Index("name"), Index("entryId")],
)
data class EntryActorEntity(
    val entryId: String,
    val name: String,
    /** 饰演角色 */
    val role: String = "",
    /** 头像地址（远程 URL） */
    val thumb: String = "",
    /** 排列顺序（NFO actor/order），越小越靠前 */
    val order: Int = 0,
)

/**
 * 条目与类型标签的关联。
 *
 * 同理，genre 原先存成 "动作/剧情" 这样的复合串，
 * 拆成独立行之后可以直接按标签查、也能统计热门标签。
 */
@Entity(
    tableName = "entry_genres",
    primaryKeys = ["entryId", "genre"],
    indices = [Index("genre"), Index("entryId")],
)
data class EntryGenreEntity(
    val entryId: String,
    val genre: String,
)

/** 类型标签及其作品数，用于标签筛选与热门统计 */
data class GenreCount(
    val genre: String,
    val itemCount: Int,
)

/** 演员及其作品数 */
data class ActorCount(
    val name: String,
    val itemCount: Int,
)

/** 某个网盘目录里已入库的媒体数量 */
data class ParentMediaCount(
    val parentId: String,
    val itemCount: Int,
)

/**
 * 目录树节点（本地已知的目录或文件）。
 * 从 dir_entries 表查出，用于在本地重建目录结构。
 */
data class KnownDir(
    val parentId: String,
    val itemId: String,
    val name: String,
)
