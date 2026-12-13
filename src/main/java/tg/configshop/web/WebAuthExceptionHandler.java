package tg.configshop.web;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tg.configshop.web.registration.WebAuthException;
import tg.configshop.web.admin.AdminController;

@RestControllerAdvice(assignableTypes = {WebRegistrationController.class, WebAuthenticationController.class,
        WebDashboardController.class, WebOperationsController.class, WebTopUpController.class,
        WebRenewalController.class, WebPromoCodeController.class, WebTrafficPurchaseController.class,
        WebSupportChatController.class, AdminController.class})
public class WebAuthExceptionHandler {
    @ExceptionHandler(WebAuthException.class)
    public ResponseEntity<ErrorResponse> authError(WebAuthException exception) {
        var response = ResponseEntity.status(exception.getStatus());
        if (exception.getRetryAfterSeconds() != null) {
            response.header(HttpHeaders.RETRY_AFTER, exception.getRetryAfterSeconds().toString());
        }
        return response.body(new ErrorResponse(exception.getError(), exception.getMessage()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ErrorResponse> invalidRequest(Exception exception) {
        return ResponseEntity.badRequest().body(new ErrorResponse("invalid_request", "Проверьте данные запроса."));
    }

    public record ErrorResponse(String error, String message) { }
}
