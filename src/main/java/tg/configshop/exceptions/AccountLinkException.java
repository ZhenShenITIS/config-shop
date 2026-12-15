package tg.configshop.exceptions;

import lombok.Getter;

@Getter
public class AccountLinkException extends RuntimeException {
    private final String error;

    public AccountLinkException(String error, String message) {
        super(message);
        this.error = error;
    }
}
