package com.interviewme.listener;

import com.interviewme.event.ChatCreditsExhaustedEvent;
import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.service.EmailNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Spec 048 — on credits exhaustion: email the admin AND the profile owner, at
 * most once per tenant per cooldown window (default 60 min). The event fires on
 * every rejected visitor message, so the cooldown is what turns a presentation
 * burst into a single actionable alert.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ChatCreditsExhaustedListener {

    private final EmailNotificationService emailNotificationService;
    private final ProfileRepository profileRepository;
    private final UserRepository userRepository;

    @Value("${alerts.credits.cooldown-minutes:60}")
    private long cooldownMinutes;

    private final ConcurrentHashMap<Long, Instant> lastAlertPerTenant = new ConcurrentHashMap<>();

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    public void onCreditsExhausted(ChatCreditsExhaustedEvent event) {
        Instant now = Instant.now();
        Instant last = lastAlertPerTenant.get(event.tenantId());
        if (last != null && Duration.between(last, now).toMinutes() < cooldownMinutes) {
            log.debug("Credits-exhausted alert suppressed by cooldown tenantId={}", event.tenantId());
            return;
        }
        lastAlertPerTenant.put(event.tenantId(), now);

        log.warn("Chat credits exhausted tenantId={} slug={} — alerting admin + owner",
            event.tenantId(), event.profileSlug());

        emailNotificationService.sendAdminAlert(
            "Chat credits exhausted — tenant " + event.tenantId() + " (" + event.profileSlug() + ")",
            """
            Public-profile chat rejected visitor messages: credits exhausted.

            Tenant: %d
            Profile slug: %s

            Visitors are receiving the incident message with a leave-contact option.
            Top up the tenant's wallet or add it to billing.unlimited-tenants.
            """.formatted(event.tenantId(), event.profileSlug()));

        profileRepository.findBySlugAndDeletedAtIsNull(event.profileSlug())
            .flatMap(profile -> userRepository.findById(profile.getUserId()))
            .ifPresentOrElse(owner -> {
                String firstName = resolveFirstName(owner, event.profileSlug());
                emailNotificationService.sendCreditsExhaustedEmail(
                    owner.getEmail(), firstName, event.profileSlug());
            }, () -> log.warn("Could not resolve owner for slug={} — owner email skipped", event.profileSlug()));
    }

    private String resolveFirstName(User owner, String slug) {
        return profileRepository.findBySlugAndDeletedAtIsNull(slug)
            .map(Profile::getFullName)
            .filter(n -> n != null && !n.isBlank())
            .map(n -> n.split(" ")[0])
            .orElse("there");
    }
}
