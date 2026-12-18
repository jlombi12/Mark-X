package com.example.mark2.domain.agent.skills

import com.example.mark2.data.ProposalItem
import com.example.mark2.data.VaultRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

class SystemProposalSkill(private val repository: VaultRepository) : Skill {
    override val skillId: String = "system_proposal"
    override val compactTriggerSignature: String =
        "system_proposal(type: String, content: String, actionLabel: String) - Generates a structural Proposal in the Action Center to address recurring blind spots or structural conflicts."

    override suspend fun execute(params: JsonObject): SkillResult {
        val type = params["type"]?.jsonPrimitive?.content ?: "research"
        val content = params["content"]?.jsonPrimitive?.content ?: return SkillResult(
            success = false,
            data = "",
            errorMessage = "Missing 'content' parameter"
        )
        val actionLabel = params["actionLabel"]?.jsonPrimitive?.content ?: "Approve"

        return try {
            val proposal = ProposalItem(
                index = repository.proposals.value.size,
                type = type,
                content = content,
                actionLabel = actionLabel
            )
            repository.saveProposals(repository.proposals.value + proposal)
            SkillResult(true, "Proposal generated successfully in Action Center.")
        } catch (e: Exception) {
            SkillResult(false, "", "Error generating proposal: ${e.message}")
        }
    }
}
