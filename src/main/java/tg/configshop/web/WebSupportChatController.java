package tg.configshop.web;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;
import tg.configshop.services.SupportChatService;
import tg.configshop.services.SupportChatService.ChatNotFoundException;
import tg.configshop.services.SupportChatService.MessageConflictException;
import tg.configshop.storage.SupportPhotoStorage.InvalidPhotoException;
import tg.configshop.web.WebAuthExceptionHandler.ErrorResponse;
import tg.configshop.web.security.WebPrincipal;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class WebSupportChatController {
    private final SupportChatService chat;

    @GetMapping("/me/support/messages")
    public SupportChatService.MessagePage customerMessages(@AuthenticationPrincipal WebPrincipal principal,
                                                           @RequestParam(required = false) UUID before) {
        return chat.messages(principal.accountId(), before);
    }

    @PostMapping(path = "/me/support/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SupportChatService.Message sendCustomerMessage(@AuthenticationPrincipal WebPrincipal principal,
                                                          @RequestParam UUID requestId,
                                                          @RequestParam(required = false) String text,
                                                          @RequestParam(required = false) MultipartFile photo) throws IOException {
        return chat.send(principal.accountId(), null, requestId, text, photo == null ? null : photo.getBytes());
    }

    @GetMapping("/me/support/messages/{messageId}/photo")
    public ResponseEntity<byte[]> customerPhoto(@AuthenticationPrincipal WebPrincipal principal, @PathVariable UUID messageId) {
        return photo(principal.accountId(), messageId);
    }

    @GetMapping("/admin/support/chats")
    public SupportChatService.ConversationPage conversations(@RequestParam(defaultValue = "") String search,
                                                              @RequestParam(defaultValue = "false") boolean awaitingReply,
                                                              @RequestParam(defaultValue = "0") int page) {
        return chat.conversations(search, awaitingReply, page);
    }

    @GetMapping("/admin/support/chats/{accountId}/messages")
    public SupportChatService.MessagePage adminMessages(@PathVariable UUID accountId,
                                                        @RequestParam(required = false) UUID before) {
        return chat.messages(accountId, before);
    }

    @PostMapping(path = "/admin/support/chats/{accountId}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public SupportChatService.Message sendAdminMessage(@AuthenticationPrincipal WebPrincipal principal,
                                                       @PathVariable UUID accountId, @RequestParam UUID requestId,
                                                       @RequestParam(required = false) String text,
                                                       @RequestParam(required = false) MultipartFile photo) throws IOException {
        return chat.send(accountId, principal.webUserId(), requestId, text, photo == null ? null : photo.getBytes());
    }

    @GetMapping("/admin/support/chats/{accountId}/messages/{messageId}/photo")
    public ResponseEntity<byte[]> adminPhoto(@PathVariable UUID accountId, @PathVariable UUID messageId) {
        return photo(accountId, messageId);
    }

    private ResponseEntity<byte[]> photo(UUID accountId, UUID messageId) {
        var photo = chat.photo(accountId, messageId);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(photo.mediaType()))
                .cacheControl(CacheControl.noStore()).body(photo.bytes());
    }

    @ExceptionHandler(ChatNotFoundException.class)
    ResponseEntity<ErrorResponse> notFound() {
        return error(HttpStatus.NOT_FOUND, "chat_not_found", "Чат или фото недоступны.");
    }

    @ExceptionHandler(MessageConflictException.class)
    ResponseEntity<ErrorResponse> conflict() {
        return error(HttpStatus.CONFLICT, "message_conflict", "Не удалось отправить сообщение. Попробуйте ещё раз.");
    }

    @ExceptionHandler(InvalidPhotoException.class)
    ResponseEntity<ErrorResponse> invalidPhoto() {
        return error(HttpStatus.BAD_REQUEST, "invalid_photo", "Прикрепите фото JPEG или PNG до 5 МБ и 16 мегапикселей.");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorResponse> photoTooLarge() {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "photo_too_large", "Фото должно весить не больше 5 МБ.");
    }

    @ExceptionHandler({IllegalArgumentException.class, MissingServletRequestParameterException.class})
    ResponseEntity<ErrorResponse> invalidRequest() {
        return error(HttpStatus.BAD_REQUEST, "invalid_request", "Проверьте текст сообщения и вложение.");
    }

    private static ResponseEntity<ErrorResponse> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ErrorResponse(code, message));
    }
}
