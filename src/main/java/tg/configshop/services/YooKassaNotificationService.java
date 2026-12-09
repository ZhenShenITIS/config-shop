package tg.configshop.services;

public interface YooKassaNotificationService {
    void reconcileYooKassaPayment(String paymentId);
    void recordYooKassaRefund(String refundId);
}
