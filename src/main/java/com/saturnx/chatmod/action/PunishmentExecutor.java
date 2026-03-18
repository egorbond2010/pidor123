package com.saturnx.chatmod.action;

import com.saturnx.chatmod.config.RuleDefinition;

public class PunishmentExecutor {

    /**
     * Builds a punishment command string based on the rule definition and the sender's name.
     * Uses the rule's commandTemplate if present, otherwise builds /tempmute NICK duration reason.
     */
    public String buildCommand(RuleDefinition rule, String sender) {
        if (rule.commandTemplate != null && !rule.commandTemplate.isEmpty()) {
            return rule.commandTemplate
                    .replace("{player}", sender)
                    .replace("{NICK}", sender)
                    .replace("NICK", sender)
                    .replace("{reason}", rule.reason != null ? rule.reason : rule.name)
                    .replace("{duration}", rule.duration != null ? rule.duration : "2h");
        }

        String reason = rule.reason != null ? rule.reason : (rule.name != null ? rule.name : rule.id);
        String duration = rule.duration != null ? rule.duration : "2h";
        return "/tempmute " + sender + " " + duration + " " + reason;
    }
}
