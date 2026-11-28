package com.interviewme.service;

import com.interviewme.config.NotificationProperties;
import com.interviewme.model.Profile;
import com.interviewme.model.User;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
@RequiredArgsConstructor
@Slf4j
public class EmailNotificationService {

    private final JavaMailSender mailSender;
    private final ProfileRepository profileRepository;
    private final UserRepository userRepository;
    private final NotificationProperties notificationProperties;

    /** Environment label stamped on admin alerts — see {@link #sendAdminAlert}. */
    @Value("${interviewme.env-name:dev}")
    private String envName;

    public void sendVisitorChatNotification(Long profileId, String visitorName, String visitorCompany, String visitorJobRole, String locale) {
        if (!notificationProperties.isEnabled()) {
            log.debug("Email notifications disabled, skipping for profileId={}", profileId);
            return;
        }

        Profile profile = profileRepository.findById(profileId).orElse(null);
        if (profile == null) {
            log.warn("Profile not found for notification: profileId={}", profileId);
            return;
        }

        User user = userRepository.findById(profile.getUserId()).orElse(null);
        if (user == null) {
            log.warn("User not found for notification: userId={}", profile.getUserId());
            return;
        }

        String recipientEmail = user.getEmail();
        String visitorsUrl = notificationProperties.getBaseUrl() + "/visitors";
        String firstName = profile.getFullName().split(" ")[0];

        // Spec 061 follow-up — this e-mail goes to the OWNER: their profile locale decides; the
        // visitor's locale is only a last-resort hint while the owner's preference is unknown.
        String lang = emailLanguage(profile.getLocale() != null ? profile.getLocale() : locale);

        String subject = switch (lang) {
            case "pt-BR" -> "Alguem entrevistou seu perfil no Interview Me!";
            case "es" -> "Alguien entrevisto tu perfil en Interview Me!";
            default -> "Someone interviewed your profile on Interview Me!";
        };

        String body;
        if ("es".equals(lang)) {
            body = """
                    Hola %s,

                    Tuviste un visitante en tu perfil de Interview Me!

                    Visitante: %s
                    Empresa: %s
                    Cargo: %s

                    Hizo preguntas sobre tu experiencia a traves del chat de tu perfil publico.

                    Ver tus visitantes: %s

                    --
                    Interview Me - Live Resume & Career Copilot
                    """.formatted(firstName,
                    visitorName != null ? visitorName : "Anonimo",
                    visitorCompany != null ? visitorCompany : "No informado",
                    visitorJobRole != null ? visitorJobRole : "No informado",
                    visitorsUrl);
        } else if ("pt-BR".equals(lang)) {
            body = """
                    Oi %s,

                    Voce recebeu um visitante no seu perfil do Interview Me!

                    Visitante: %s
                    Empresa: %s
                    Cargo: %s

                    Eles fizeram perguntas sobre sua experiencia atraves do chat do seu perfil publico.

                    Ver seus visitantes: %s

                    --
                    Interview Me - Live Resume & Career Copilot
                    """.formatted(firstName,
                    visitorName != null ? visitorName : "Anonimo",
                    visitorCompany != null ? visitorCompany : "Nao informado",
                    visitorJobRole != null ? visitorJobRole : "Nao informado",
                    visitorsUrl);
        } else {
            body = """
                    Hi %s,

                    You had a visitor on your Interview Me profile!

                    Visitor: %s
                    Company: %s
                    Role: %s

                    They asked questions about your experience through your public profile chat.

                    View your visitors: %s

                    --
                    Interview Me - Live Resume & Career Copilot
                    """.formatted(firstName,
                    visitorName != null ? visitorName : "Anonymous",
                    visitorCompany != null ? visitorCompany : "Not provided",
                    visitorJobRole != null ? visitorJobRole : "Not provided",
                    visitorsUrl);
        }

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(notificationProperties.getFrom());
            message.setTo(recipientEmail);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
            log.info("Visitor chat notification sent to={} for profileId={} visitor={} company={} locale={}",
                    recipientEmail, profileId, visitorName, visitorCompany, locale);
        } catch (Exception e) {
            log.error("Failed to send visitor chat notification to={}: {}", recipientEmail, e.getMessage());
        }
    }

    public void sendWelcomeEmail(String recipientEmail, String tenantName, String locale) {
        if (!notificationProperties.isEnabled()) {
            log.debug("Email notifications disabled, skipping welcome email for {}", recipientEmail);
            return;
        }

        String baseUrl = notificationProperties.getBaseUrl();
        String lang = emailLanguage(locale);

        String subject = switch (lang) {
            case "pt-BR" -> "Bem-vindo ao Interview Me!";
            case "es" -> "Bienvenido a Interview Me!";
            default -> "Welcome to Interview Me!";
        };

        String body = "es".equals(lang)
                ? """
                Hola %s,

                Bienvenido a Interview Me! Nos alegra tenerte aqui.

                Proximos pasos para configurar tu perfil:

                1. Completa tu perfil: Agrega tu nombre, titulo profesional, resumen y experiencias.
                   Tambien puedes importar datos de LinkedIn para agilizar el proceso.

                2. Tu perfil publico: Despues de completar tu perfil, tendras una pagina publica
                   donde reclutadores y empresas pueden conocer tu experiencia.
                   Tu URL sera: %s/p/tu-slug

                3. Asistente de Carrera con IA: Tu perfil publico tendra un chat con IA integrado.
                   Los reclutadores pueden hacer preguntas sobre tu experiencia, habilidades y proyectos,
                   y el asistente responde con base en tu perfil.

                Accede a tu cuenta: %s/dashboard

                Si tienes alguna duda, estamos aqui para ayudarte!

                --
                Interview Me - Live Resume & Career Copilot
                """.formatted(tenantName, baseUrl, baseUrl)
                : "pt-BR".equals(lang)
                ? """
                Oi %s,

                Bem-vindo ao Interview Me! Estamos felizes em ter voce aqui.

                Proximos passos para configurar seu perfil:

                1. Preencha seu perfil: Adicione seu nome, titulo profissional, resumo e experiencias.
                   Voce tambem pode importar dados do LinkedIn para agilizar o processo.

                2. Seu perfil publico: Apos preencher seu perfil, voce tera uma pagina publica
                   onde recrutadores e empresas podem conhecer sua experiencia.
                   Sua URL sera: %s/p/seu-slug

                3. Assistente de Carreira com IA: Seu perfil publico tera um chat com IA integrado.
                   Recrutadores podem fazer perguntas sobre sua experiencia, habilidades e projetos,
                   e o assistente responde com base no seu perfil.

                Acesse sua conta: %s/dashboard

                Qualquer duvida, estamos aqui para ajudar!

                --
                Interview Me - Live Resume & Career Copilot
                """.formatted(tenantName, baseUrl, baseUrl)
                : """
                Hi %s,

                Welcome to Interview Me! We're excited to have you here.

                Next steps to set up your profile:

                1. Fill in your profile: Add your name, professional headline, summary, and experiences.
                   You can also import data from LinkedIn to speed up the process.

                2. Your public profile: Once your profile is set up, you'll have a public page
                   where recruiters and companies can learn about your experience.
                   Your URL will be: %s/p/your-slug

                3. AI Career Assistant: Your public profile will have an integrated AI chat.
                   Recruiters can ask questions about your experience, skills, and projects,
                   and the assistant responds based on your profile.

                Access your account: %s/dashboard

                If you have any questions, we're here to help!

                --
                Interview Me - Live Resume & Career Copilot
                """.formatted(tenantName, baseUrl, baseUrl);

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(notificationProperties.getFrom());
            message.setTo(recipientEmail);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
            log.info("Welcome email sent to={}", recipientEmail);
        } catch (Exception e) {
            log.error("Failed to send welcome email to={}: {}", recipientEmail, e.getMessage());
        }
    }

    /**
     * Spec 061 — which template a locale picks: {@code pt-BR}, {@code es} or {@code en} (fallback,
     * also for unsupported locales). Bodies are ASCII-only on purpose (same as the pt-BR ones).
     */
    static String emailLanguage(String locale) {
        String normalized = LocaleResolverService.normalize(locale);
        return normalized == null ? "en" : normalized;
    }

    public void sendTestEmail(String to) {
        String subject = "Interview Me - Test Email";
        String body = """
                This is a test email from Interview Me.

                If you received this, your email configuration is working correctly!

                Email notifications enabled: %s
                Configured from: %s
                Base URL: %s

                --
                Interview Me - Live Resume & Career Copilot
                """.formatted(
                notificationProperties.isEnabled(),
                notificationProperties.getFrom(),
                notificationProperties.getBaseUrl());

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(notificationProperties.getFrom());
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        mailSender.send(message);
        log.info("Test email sent to={}", to);
    }

    public boolean sendRecruiterContactEmail(String candidateEmail, String candidateFirstName,
                                              String recruiterDisplayName, String contactType,
                                              String subject, String body, String videoLink) {
        if (!notificationProperties.isEnabled()) {
            log.debug("Email notifications disabled, skipping recruiter contact email");
            return false;
        }

        String fullSubject = "[Interview Me] " + subject;
        StringBuilder text = new StringBuilder();
        text.append("Hi ").append(candidateFirstName).append(",\n\n");
        text.append(recruiterDisplayName).append(" reached out via Interview Me.\n\n");
        text.append("Type: ").append(contactType).append("\n\n");
        text.append("Message:\n").append(body).append("\n\n");
        if (videoLink != null && !videoLink.isBlank()) {
            text.append("Video link proposed: ").append(videoLink).append("\n\n");
        }
        text.append("Open your inbox to reply: ").append(notificationProperties.getBaseUrl()).append("/notifications\n\n");
        text.append("--\nInterview Me - Live Resume & Career Copilot\n");

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(notificationProperties.getFrom());
            message.setTo(candidateEmail);
            message.setSubject(fullSubject);
            message.setText(text.toString());
            mailSender.send(message);
            log.info("Recruiter contact email sent to={} type={} from={}", candidateEmail, contactType, recruiterDisplayName);
            return true;
        } catch (Exception e) {
            log.error("Failed to send recruiter contact email to={}: {}", candidateEmail, e.getMessage());
            return false;
        }
    }

    /**
     * Spec 048 — plain-text operational alert to the platform admin
     * ({@code notification.email.admin-to}, falling back to {@code from}).
     * Never throws; returns whether the send was attempted successfully.
     *
     * <p>Every alert is stamped with {@code interviewme.env-name} — as a
     * {@code [PROD]} / {@code [DEV]} subject prefix and as the first body line —
     * because a DEV load-test alert was once read as a PROD outage. Callers only
     * supply the incident-specific subject and body.</p>
     */
    public boolean sendAdminAlert(String subject, String body) {
        if (!notificationProperties.isEnabled()) {
            log.warn("Email notifications disabled — admin alert NOT sent: {}", subject);
            return false;
        }
        String to = notificationProperties.resolveAdminTo();
        if (to == null || to.isBlank()) {
            log.warn("No admin alert recipient configured — alert NOT sent: {}", subject);
            return false;
        }
        try {
            String env = resolveEnvName();
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(notificationProperties.getFrom());
            message.setTo(to);
            message.setSubject("[Interview Me ALERT] [" + env.toUpperCase(Locale.ROOT) + "] " + subject);
            message.setText("Environment: " + env + "\n\n"
                    + body + "\n\n--\nInterview Me - automated operational alert\n");
            mailSender.send(message);
            log.info("Admin alert email sent to={} env={} subject={}", to, env, subject);
            return true;
        } catch (Exception e) {
            log.error("Failed to send admin alert email: {}", e.getMessage());
            return false;
        }
    }

    private String resolveEnvName() {
        return (envName == null || envName.isBlank()) ? "unknown" : envName.trim();
    }

    /**
     * Spec 048 — notifies the profile owner (candidate/company) that their chat
     * credits ran out while visitors were trying to talk to their profile.
     */
    public boolean sendCreditsExhaustedEmail(String ownerEmail, String ownerFirstName, String profileSlug) {
        if (!notificationProperties.isEnabled()) {
            log.debug("Email notifications disabled, skipping credits exhausted email");
            return false;
        }
        String subject = "[Interview Me] Your chat credits ran out — visitors are waiting";
        String body = """
                Hi %s,

                Visitors tried to chat with your public profile (%s/p/%s) but your
                chat credits are exhausted, so their messages could not be processed.

                Top up your credits (or review your plan) to keep the conversation going:
                %s/dashboard

                Visitors are being offered the option to leave their contact so you
                can follow up.

                --
                Interview Me - Live Resume & Career Copilot
                """.formatted(ownerFirstName, notificationProperties.getBaseUrl(), profileSlug,
                notificationProperties.getBaseUrl());
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(notificationProperties.getFrom());
            message.setTo(ownerEmail);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
            log.info("Credits exhausted email sent to={} slug={}", ownerEmail, profileSlug);
            return true;
        } catch (Exception e) {
            log.error("Failed to send credits exhausted email to={}: {}", ownerEmail, e.getMessage());
            return false;
        }
    }

    public void sendApplicationStatusEmail(String candidateEmail, String jobTitle, String newStatus) {
        if (!notificationProperties.isEnabled()) {
            log.debug("Email notifications disabled, skipping application status email");
            return;
        }

        String subject = "Application Update: " + jobTitle;
        String body = """
                Hi,

                Your application for "%s" has been updated.

                New status: %s

                Log in to your account for more details: %s/dashboard

                --
                Interview Me - Live Resume & Career Copilot
                """.formatted(jobTitle, newStatus, notificationProperties.getBaseUrl());

        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(notificationProperties.getFrom());
            message.setTo(candidateEmail);
            message.setSubject(subject);
            message.setText(body);
            mailSender.send(message);
            log.info("Application status email sent to={} job={} status={}", candidateEmail, jobTitle, newStatus);
        } catch (Exception e) {
            log.error("Failed to send application status email to={}: {}", candidateEmail, e.getMessage());
        }
    }
}
