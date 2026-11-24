package dev.pulse.auth;

import dev.pulse.config.PulseProperties;
import dev.pulse.config.SecurityConfig;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Tells the login page which OAuth buttons to show. */
@RestController
public class ProvidersController {
    private final PulseProperties props;

    public ProvidersController(PulseProperties props) {
        this.props = props;
    }

    @GetMapping("/api/v1/auth/providers")
    public List<String> providers() {
        return SecurityConfig.oauthRegistrations(props).stream().map(r -> r.getRegistrationId()).toList();
    }
}
