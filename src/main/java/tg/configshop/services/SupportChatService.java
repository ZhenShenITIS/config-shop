package tg.configshop.services;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tg.configshop.model.SupportMessage;
import tg.configshop.repositories.SupportChatRepository;
import tg.configshop.repositories.SupportChatRepository.Conversation;
import tg.configshop.storage.SupportPhotoStorage;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class SupportChatService {
    private static final int MESSAGE_PAGE_SIZE = 30;
    private static final int CONVERSATION_PAGE_SIZE = 25;
    private final SupportChatRepository chats;
    private final SupportPhotoStorage photos;
    private final TransactionTemplate writes;
    private final TransactionTemplate reads;

    public SupportChatService(SupportChatRepository chats, SupportPhotoStorage photos, PlatformTransactionManager transactions) {
        this.chats = chats;
        this.photos = photos;
        writes = new TransactionTemplate(transactions);
        reads = new TransactionTemplate(transactions);
        reads.setReadOnly(true);
    }

    @Transactional(readOnly = true)
    public ConversationPage conversations(String search, boolean awaitingReply, int page) {
        if (page < 0 || search.length() > 320) throw new IllegalArgumentException();
        var rows = chats.conversations(search.strip(), awaitingReply, (long) page * CONVERSATION_PAGE_SIZE,
                CONVERSATION_PAGE_SIZE + 1);
        boolean hasNext = rows.size() > CONVERSATION_PAGE_SIZE;
        return new ConversationPage(hasNext ? rows.subList(0, CONVERSATION_PAGE_SIZE) : rows, hasNext);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MessagePage messages(UUID accountId, UUID before) {
        if (!chats.hasWebUser(accountId)) throw new ChatNotFoundException();
        var rows = chats.messages(accountId, before, MESSAGE_PAGE_SIZE + 1);
        boolean hasMore = rows.size() > MESSAGE_PAGE_SIZE;
        var page = hasMore ? rows.subList(0, MESSAGE_PAGE_SIZE) : rows;
        return new MessagePage(page.reversed().stream().map(Message::from).toList(),
                hasMore ? page.getLast().id() : null);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public Message send(UUID accountId, UUID operatorId, UUID requestId, String text, byte[] image) {
        String body = text == null || text.isBlank() ? null : text.strip();
        if (requestId == null || (body == null && image == null) ||
                (body != null && (body.length() > 4000 || body.indexOf(0) >= 0))) {
            throw new IllegalArgumentException();
        }

        var photo = image == null ? null : photos.save(image);
        var enlisted = new AtomicBoolean();
        try {
            return writes.execute(status -> {
                if (!chats.lockAccount(accountId) || !chats.hasWebUser(accountId)) throw new ChatNotFoundException();
                var previous = chats.byRequest(accountId, requestId);
                if (previous.isPresent()) {
                    var message = previous.get();
                    if (!Objects.equals(operatorId, message.operatorId())) throw new MessageConflictException();
                    return Message.from(message);
                }
                if (photo != null) {
                    // A confirmed rollback can remove the file. An uncertain commit must keep it.
                    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            if (status == STATUS_ROLLED_BACK) photos.discard(photo.id());
                        }
                    });
                    enlisted.set(true);
                }
                return Message.from(chats.add(accountId, operatorId, requestId, body, photo));
            });
        } finally {
            if (photo != null && !enlisted.get()) photos.discard(photo.id());
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PhotoContent photo(UUID accountId, UUID messageId) {
        var photo = reads.execute(status -> chats.photo(accountId, messageId).orElseThrow(ChatNotFoundException::new));
        var bytes = photos.read(photo.id());
        if (bytes == null) throw new ChatNotFoundException();
        return new PhotoContent(photo.mediaType(), bytes);
    }

    public record ConversationPage(List<Conversation> items, boolean hasNext) { }
    public record MessagePage(List<Message> items, UUID nextBefore) { }
    public record Message(UUID id, String sender, String text, boolean hasPhoto, Instant createdAt) {
        private static Message from(SupportMessage message) {
            return new Message(message.id(), message.operatorId() == null ? "CUSTOMER" : "SUPPORT",
                    message.body(), message.photo() != null, message.createdAt());
        }
    }
    public record PhotoContent(String mediaType, byte[] bytes) { }

    public static class ChatNotFoundException extends RuntimeException { }
    public static class MessageConflictException extends RuntimeException { }
}
