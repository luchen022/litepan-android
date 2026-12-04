package top.literpan.app.domain

/**
 * 文件夹勾选状态的递归聚合。
 *
 * 需求场景：
 * ```
 * A/
 *   A1/  ← 里面 10 个子目录，每个 10 个视频，全部选中
 *     B1/ B2/ ... B10/
 *   A2/ ... A10/
 * ```
 * 期望显示：
 * - A1    全满（它自己的子树全选）
 * - A    半满（A1 满、A2..A10 空）
 * - B 各  全满
 * - A2..A10 空
 *
 * 这是**自底向上汇总**：父节点状态由所有子孙决定，不能只看自己那一层的文件。
 */
object FolderSelectionAggregator {

    /**
     * 一个目录的聚合结果。
     *
     * @param total 子树里**已知**的可入库视频总数
     * @param selected 子树里被选中的数量
     * @param known 该子树是否被扫描过（false 表示里面有什么完全不知道）
     */
    data class Aggregate(
        val total: Int = 0,
        val selected: Int = 0,
        val known: Boolean = false,
        /**
         * 子树里是否还有**未知**分支（没扫描过的目录）。
         *
         * 有未知分支时不能判定「全选」—— 不知道的部分里可能还有没选的内容。
         * 这正是「已知部分全选但整体不确定」的情况。
         */
        val hasUnknown: Boolean = false,
    ) {
        /** 全选：内容已知且不为空、全部选中，且没有未知分支 */
        val allSelected: Boolean get() =
            known && !hasUnknown && total > 0 && selected >= total

        /** 部分选中 */
        val partial: Boolean get() = known && selected > 0 && selected < total

        /** 已知但没有选中任何一项 */
        val knownEmpty: Boolean get() = known && selected == 0
    }

    /**
     * 计算每个目录的聚合状态。
     *
     * @param dirs 目录树节点，parentId 为 null 表示根
     * @param visited 扫描覆盖到的目录 id。没被扫描过的目录视为「未知」
     * @param filesByDir 每个目录**直接**包含的可入库视频数
     * @param selectedByDir 每个目录**直接**被选中的视频数
     */
    fun aggregate(
        dirs: List<ScannedDir>,
        visited: Set<String>,
        filesByDir: Map<String, Int>,
        selectedByDir: Map<String, Int>,
    ): Map<String, Aggregate> {
        if (dirs.isEmpty()) return emptyMap()

        val childrenOf = HashMap<String, MutableList<ScannedDir>>()
        for (dir in dirs) {
            val parent = dir.parentId ?: continue
            childrenOf.getOrPut(parent) { mutableListOf() } += dir
        }

        // 计算每个节点到根的深度，用于「先算子再算父」
        val byId = dirs.associateBy { it.dirId }
        val depthOf = HashMap<String, Int>(dirs.size)

        fun depthOfNode(id: String): Int {
            depthOf[id]?.let { return it }
            var d = 0
            var cur = byId[id]?.parentId
            var guard = 0
            while (cur != null && guard < dirs.size) {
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

        dirs.forEach { depthOfNode(it.dirId) }

        val result = HashMap<String, Aggregate>(dirs.size)
        val ordered = dirs.sortedByDescending { depthOf[it.dirId] ?: 0 }

        for (dir in ordered) {
            var total = filesByDir[dir.dirId] ?: 0
            var selected = selectedByDir[dir.dirId] ?: 0
            val selfKnown = dir.dirId in visited
            var known = selfKnown
            // 自己没扫描过，或者任何子孙还有未知分支，整个子树就算有未知
            var hasUnknown = !selfKnown

            childrenOf[dir.dirId]?.forEach { child ->
                val childAgg = result[child.dirId] ?: Aggregate()
                total += childAgg.total
                selected += childAgg.selected
                known = known || childAgg.known
                hasUnknown = hasUnknown || childAgg.hasUnknown
            }

            result[dir.dirId] = Aggregate(
                total = total,
                selected = selected,
                known = known,
                hasUnknown = hasUnknown,
            )
        }

        return result
    }
}
