package com.example.mark2.domain.agent.skills

import kotlinx.serialization.json.JsonObject

data class SkillResult(
    val success: Boolean,
    val data: String,
    val errorMessage: String? = null
)

interface Skill {
    val skillId: String
    val compactTriggerSignature: String
    suspend fun execute(params: JsonObject): SkillResult
}
