package com.interviewme.consent;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spec 039 — what a forget-me request actually removed. Returned to the UI
 * and stored (as metadata) on the FORGET_ME proof row.
 */
public record ForgetMeResult(
    int deletedChatSessions,
    int deletedChatMessages,
    int deletedLeads,
    int deletedVisitors,
    int deletedVisits,
    int anonymizedConsents,
    int deletedRagAudits
) {
    /** Pre-spec-050 arity, kept so existing call sites and tests stay valid. */
    public ForgetMeResult(int deletedChatSessions, int deletedChatMessages, int deletedLeads,
                          int deletedVisitors, int deletedVisits, int anonymizedConsents) {
        this(deletedChatSessions, deletedChatMessages, deletedLeads,
            deletedVisitors, deletedVisits, anonymizedConsents, 0);
    }

    public boolean nothingToDelete() {
        return deletedChatSessions == 0 && deletedChatMessages == 0 && deletedLeads == 0
            && deletedVisitors == 0 && deletedVisits == 0 && anonymizedConsents == 0
            && deletedRagAudits == 0;
    }

    public Map<String, Object> toMetadata() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deletedChatSessions", deletedChatSessions);
        m.put("deletedChatMessages", deletedChatMessages);
        m.put("deletedLeads", deletedLeads);
        m.put("deletedVisitors", deletedVisitors);
        m.put("deletedVisits", deletedVisits);
        m.put("anonymizedConsents", anonymizedConsents);
        m.put("deletedRagAudits", deletedRagAudits);
        return m;
    }
}
