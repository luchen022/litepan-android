package top.literpan.app.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import top.literpan.app.AppContainer
import top.literpan.app.data.local.EntryActorEntity
import top.literpan.app.data.local.EntryGenreEntity

/**
 * 播放历史页的详情状态。
 *
 * 历史点进去要和首页一样看详情页，所以要能加载指定条目的
 * 演员/类型关联数据 —— 这两个来自关联表，不是 JSON 字段。
 */
class HistoryViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.libraryRepository

    private val _actors = MutableStateFlow<List<EntryActorEntity>>(emptyList())
    val actors: StateFlow<List<EntryActorEntity>> = _actors.asStateFlow()

    private val _genres = MutableStateFlow<List<EntryGenreEntity>>(emptyList())
    val genres: StateFlow<List<EntryGenreEntity>> = _genres.asStateFlow()

    /** 按 id 加载关联数据。切换条目时先清空，避免显示上一个条目的演员 */
    fun loadRelations(entryId: String) {
        _actors.value = emptyList()
        _genres.value = emptyList()
        viewModelScope.launch {
            runCatching { repo.actorsOf(entryId) to repo.genresOf(entryId) }
                .onSuccess { (a, g) ->
                    _actors.value = a
                    _genres.value = g
                }
        }
    }

    fun clearRelations() {
        _actors.value = emptyList()
        _genres.value = emptyList()
    }
}
