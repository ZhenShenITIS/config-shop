package tg.configshop.web;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tg.configshop.services.YooKassaNotificationService;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class YooKassaWebhookController {
    private final YooKassaNotificationService notifications;

    @PostMapping(path = "/api/webhooks/yookassa", consumes = MediaType.APPLICATION_JSON_VALUE)
    public void receive(@RequestBody Notification body) {
        if (!"notification".equals(body.type()) || body.event() == null || body.event().isBlank()
                || body.object() == null || body.object().id() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String id = body.object().id().toString();
        try {
            switch (body.event()) {
                case "payment.succeeded", "payment.canceled" -> notifications.reconcileYooKassaPayment(id);
                case "refund.succeeded" -> notifications.recordYooKassaRefund(id);
                default -> { }
            }
        } catch (RestClientException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not verify YooKassa notification", e);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Notification(String type, String event, @JsonProperty("object") NotifiedObject object) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NotifiedObject(UUID id) {}
}
