package homecontrol.impl.slack;

import io.vertx.core.json.JsonObject;
import org.junit.jupiter.api.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class SlackServiceTest {

    @Test
    void specialCharactersSurviveTheFormEncoding() {
        String text = "Battery 42%, target 60%\n1+1 & \"quoted\" é";

        String body = SlackService.formBody(new JsonObject().put("text", text));

        assertTrue(body.startsWith("payload="));
        String value = body.substring("payload=".length());
        assertFalse(value.contains("&"));
        assertEquals(text, new JsonObject(URLDecoder.decode(value, StandardCharsets.UTF_8)).getString("text"));
    }
}
