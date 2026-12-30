package com.aicode.lancmd.net

import com.aicode.lancmd.Target

/** A missing explicitly selected peer must never become the first other responder. */
internal object TargetRouting {
    fun pick(last:Target?,found:List<AgentInfo>,selected:Boolean):AgentInfo? {
        val wanted=last?.identity.orEmpty()
        val matching=found.firstOrNull{last!=null && wanted.isNotBlank() && it.identity==wanted && it.port==last.port}
        if(selected)return matching
        return matching ?: found.firstOrNull()
    }
}
