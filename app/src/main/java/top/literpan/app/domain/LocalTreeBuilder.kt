package top.literpan.app.domain

import top.literpan.app.data.local.KnownDir

/**
 * 从**本地已缓存的数据**重建目录树，并算出每个目录的入库状态。
 *
 * 关键认知：不需要重新扫描网盘。
 * - `dir_entries` 表缓存了所有浏览过/扫描过的目录与文件结构
 * - `media_entries.remoteParentId` 记录了每个已入库视频属于哪个目录
 *
 * 两者拼起来，就能在**零网络请求**的情况下算出：
 * 「A 文件夹下面整个子树的视频里，已经入库了多少、总共多少」。
 *
 * 这就是用户要的「本地的数据能重建树」。
 */
object LocalTreeBuilder {

    /**
     * 一个目录的入库状态。
     *
     * @param total 子树里已知的可入库视频总数
     * @param ingested 子树里已入库的数量
     * @param known 这个目录本身的内容是否已知（在 dir_entries 里有记录）
     */
    data class DirState(
        val total: Int = 0,
        val ingested: Int = 0,
        /** 这个目录（含子树）里至少有一部分内容是已知的 */
        val known: Boolean = false,
        /**
         * 子树里是否还有**没见过**的分支。
         *
         * 这是必须区分的关键状态：A 下有 A1..A10，
         * 只扫描过 A1，那 A 就不能说「全部收录」——
         * A2..A10 里可能还有大量视频没入库。
         */
        val hasUnknown: Boolean = false,
    ) {
        /** 全部入库：内容全知道、无未知分支、且全都进来了 */
        val fullyIngested: Boolean
            get() = known && !hasUnknown && total > 0 && ingested >= total

        /** 部分收录：进来了一部分，或者还有分支没扫过 */
        val partiallyIngested: Boolean
            get() = known && !fullyIngested && ingested > 0

        /**
         * 部分扫描：有内容已收录，但仍有没扫过的分支。
         * 这个状态要单独告诉用户 —— 不是「没入库」，是「不知道还有多少」。
         */
        val partiallyScanned: Boolean
            get() = known && hasUnknown

        /** 一个都没入库（且没有未知分支） */
        val noneIngested: Boolean
            get() = known && !hasUnknown && ingested == 0
    }

    /**
     * 重建结果。
     *
     * @param states 目录 id -> 状态
     * @param dirs 重建出的目录列表，可直接喂给 UI
     */
    data class Result(
        val states: Map<String, DirState>,
        val dirs: List<ScannedDir>,
    )

    /**
     * @param rootId 库绑定的根目录 id
     * @param dirs 本地已知的目录（dir_entries 里 isDir=1 的行）
     * @param files 本地已知的文件（dir_entries 里 isDir=0 的行）
     * @param ingestedByParent 每个目录里已入库的视频数（media_entries 按 remoteParentId 分组）
     * @param listedDirIds **列表已拉取过**的目录 id（dir_meta 里有记录）。
     *        这是「这个目录里有什么我到底知不知道」的唯一可靠依据 ——
     *        不能看 dir_entries 里有没有子行，空目录本来就没有子行。
     * @param isMedia 判断文件名是否为可入库视频
     */
    fun build(
        rootId: String,
        dirs: List<KnownDir>,
        files: List<KnownDir>,
        ingestedByParent: Map<String, Int>,
        listedDirIds: Set<String>,
        isMedia: (String) -> Boolean,
    ): Result {
        // ---------- 1. 建树：从 rootId 出发只保留可达节点 ----------
        val childrenOf = HashMap<String, MutableList<KnownDir>>()
        for (d in dirs) {
            childrenOf.getOrPut(d.parentId) { mutableListOf() } += d
        }

        // BFS 过滤出 rootId 子树内的目录，避免把别的库/别的分支混进来
        val reachable = LinkedHashMap<String, ScannedDir>()
        val queue = ArrayDeque<Pair<String, String?>>() // itemId, parentId
        queue.add(rootId to null)

        while (queue.isNotEmpty()) {
            val (id, parent) = queue.removeFirst()
            if (id in reachable) continue
            val name = if (parent == null) {
                "根目录"
            } else {
                dirs.firstOrNull { it.itemId == id }?.name ?: id
            }
            reachable[id] = ScannedDir(dirId = id, parentId = parent, name = name)
            childrenOf[id]?.forEach { child -> queue.add(child.itemId to id) }
        }

        // ---------- 2. 每个目录直接包含的视频数 ----------
        val directMedia = HashMap<String, Int>()
        for (f in files) {
            if (f.parentId !in reachable) continue
            if (!isMedia(f.name)) continue
            directMedia[f.parentId] = (directMedia[f.parentId] ?: 0) + 1
        }

        // ---------- 3. 自底向上汇总 ----------
        val byId = reachable.values.associateBy { it.dirId }
        val depthOf = HashMap<String, Int>(reachable.size)

        fun depth(id: String): Int {
            depthOf[id]?.let { return it }
            var d = 0
            var cur = byId[id]?.parentId
            var guard = 0
            while (cur != null && guard < reachable.size) {
                depthOf[cur]?.let {
                    depthOf[id] = it + d + 1
                    return depthOf[id]!!
                }
                d++
                guard++
                cur = byId[cur]?.parentId
            }
            depthOf[id] = d
            return d
        }

        reachable.keys.forEach { depth(it) }
        val ordered = reachable.values.sortedByDescending { depthOf[it.dirId] ?: 0 }

        val states = HashMap<String, DirState>(reachable.size)
        for (dir in ordered) {
            var total = directMedia[dir.dirId] ?: 0
            var ingested = ingestedByParent[dir.dirId] ?: 0
            // 在 dir_entries 里有这个目录的直接内容记录，才叫「已知」
            // 目录列表被拉取过 => 这个目录的直接内容已知
            val selfListed = dir.dirId in listedDirIds
            var known = selfListed || ingestedByParent.containsKey(dir.dirId)
            var hasUnknown = !selfListed

            childrenOf[dir.dirId]?.forEach { child ->
                val cs = states[child.itemId] ?: DirState()
                total += cs.total
                ingested += cs.ingested
                known = known || cs.known
                // 任何子分支未知，整个子树都算有未知
                hasUnknown = hasUnknown || cs.hasUnknown
            }

            states[dir.dirId] = DirState(
                total = total,
                ingested = ingested,
                known = known,
                hasUnknown = hasUnknown,
            )
        }

        return Result(states = states, dirs = reachable.values.toList())
    }
}
