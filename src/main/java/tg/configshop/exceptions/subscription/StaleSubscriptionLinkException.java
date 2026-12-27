package tg.configshop.exceptions.subscription;

public class StaleSubscriptionLinkException extends IllegalStateException {
    public StaleSubscriptionLinkException() {
        super("Subscription link has changed");
    }
}
