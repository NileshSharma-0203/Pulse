package dev.pulse.auth;

import dev.pulse.config.PulseProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/** SMTP mailer. Works with Mailpit locally and Amazon SES / Resend SMTP in production. */
@Service
public class MailService {
    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private final JavaMailSender sender;
    private final PulseProperties props;

    public MailService(JavaMailSender sender, PulseProperties props) {
        this.sender = sender;
        this.props = props;
    }

    /** Throws on failure so callers (notification worker) can retry. */
    public void send(String to, String subject, String text) {
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(props.mail().from());
        msg.setTo(to);
        msg.setSubject(subject);
        msg.setText(text);
        sender.send(msg);
    }

    /** Best-effort send for transactional account emails. */
    public void sendQuietly(String to, String subject, String text) {
        try {
            send(to, subject, text);
        } catch (Exception e) {
            log.error("Failed to send '{}' email: {}", subject, e.getMessage());
        }
    }
}
