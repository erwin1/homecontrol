package homecontrol.impl.volvo;

import io.quarkus.oidc.client.OidcClient;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;

@ApplicationScoped
public class VolvoTokenService {
    private static final Logger LOG = Logger.getLogger(VolvoTokenService.class);
    private static final String TOKEN_FILE = "config/volvo-token.properties";

    @Inject
    OidcClient client;

    private String accessToken;
    private String refreshToken;
    private long exp;

    private Instant refreshTokenStoredAt;
    private Instant lastRefreshAt;
    private boolean lastRefreshOk;
    private String lastRefreshError;

    public record Status(boolean refreshTokenPresent,
                         Instant refreshTokenStoredAt,
                         Instant accessTokenExpiresAt,
                         Instant lastRefreshAt,
                         boolean lastRefreshOk,
                         String lastRefreshError) {
    }

    @PostConstruct
    public void init() {
        try (FileReader reader = new FileReader(TOKEN_FILE)) {
            Properties properties = new Properties();
            properties.load(reader);
            refreshToken = properties.getProperty("refreshtoken");
            String storedAt = properties.getProperty("storedAt");
            refreshTokenStoredAt = storedAt != null
                    ? Instant.parse(storedAt)
                    : Instant.ofEpochMilli(new File(TOKEN_FILE).lastModified());
            LOG.info("read Volvo refresh token from " + TOKEN_FILE);
        } catch (Exception e) {
            LOG.info("could not load volvo refresh token. use /volvo-setup");
        }
    }

    public void addToken(String accessToken, long exp, String refreshToken) {
        this.accessToken = accessToken;
        this.exp = exp;
        if (refreshToken == null) {
            // keep the current refresh token when the server did not rotate it
            return;
        }
        this.refreshToken = refreshToken;
        this.refreshTokenStoredAt = Instant.now();
        try (FileWriter writer = new FileWriter(TOKEN_FILE)) {
            Properties properties = new Properties();
            properties.setProperty("refreshtoken", refreshToken);
            properties.setProperty("storedAt", refreshTokenStoredAt.toString());
            properties.store(writer, "");
        } catch (IOException e) {
            LOG.error("could not store new refreshtoken. " + e);
        }
    }

    public String getAccessToken() {
        if ((exp - 60) * 1000 < System.currentTimeMillis()) {
            refreshToken();
        }
        return accessToken;
    }

    public void refreshToken() {
        if (refreshToken == null) {
            LOG.error("cannot refresh token for Volvo. use /volvo-setup first.");
            return;
        }
        lastRefreshAt = Instant.now();
        try {
            LOG.info("refreshing Volvo tokens");
            var tokens = client.refreshTokens(refreshToken).await().atMost(Duration.ofSeconds(10));

            LOG.info("Volvo tokens refreshed" + (tokens.getRefreshToken() != null ? " (new refresh token received)" : " (no new refresh token received)"));

            addToken(tokens.getAccessToken(), tokens.getAccessTokenExpiresAt(), tokens.getRefreshToken());
            lastRefreshOk = true;
            lastRefreshError = null;
        } catch (Exception failure) {
            lastRefreshOk = false;
            lastRefreshError = failure.getMessage();
            LOG.error("Failed to refresh tokens", failure);
        }
    }

    public Status getStatus() {
        return new Status(
                refreshToken != null,
                refreshTokenStoredAt,
                accessToken != null && exp > 0 ? Instant.ofEpochSecond(exp) : null,
                lastRefreshAt,
                lastRefreshOk,
                lastRefreshError);
    }
}
