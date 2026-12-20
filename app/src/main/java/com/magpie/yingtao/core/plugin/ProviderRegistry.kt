package com.magpie.yingtao.core.plugin

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 所有上游插件的注册表。 */
object ProviderRegistry {
    val providers: List<UpstreamProvider> = buildList {
        add(WorkBuddyProvider(WorkBuddyProvider.SITES[0].id, WorkBuddyProvider.SITES[0].name, WorkBuddyProvider.SITES[0]))
        add(WorkBuddyProvider(WorkBuddyProvider.SITES[1].id, WorkBuddyProvider.SITES[1].name, WorkBuddyProvider.SITES[1]))
        add(RaccoonProvider())
        add(TraeProvider("trae-cn"))
        add(TraeProvider("trae-global"))
    }

    fun byId(id: String): UpstreamProvider? = providers.firstOrNull { it.id == id }

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyChanged() {
        _revision.value = _revision.value + 1
    }
}
