package tg.configshop.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tg.configshop.services.SubscriptionPricing;

@RestController
@EnableConfigurationProperties(WebInfoController.Seller.class)
public class WebInfoController {
    private final SubscriptionPricing pricing;
    private final Seller seller;
    private final String agreementUrl;

    public WebInfoController(SubscriptionPricing pricing, Seller seller, @Value("${AGREEMENT_URL:}") String agreementUrl) {
        this.pricing = pricing;
        this.seller = seller;
        this.agreementUrl = agreementUrl;
    }

    @GetMapping("/api/info")
    public InfoResponse info() {
        return new InfoResponse(seller, agreementUrl, pricing.catalog());
    }

    @ConfigurationProperties("web.seller")
    public record Seller(String name, String inn, String phone, String email, String address) {}

    public record InfoResponse(Seller seller, String agreementUrl, SubscriptionPricing.Catalog catalog) {}
}
