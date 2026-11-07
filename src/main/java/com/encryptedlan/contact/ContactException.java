package com.encryptedlan.contact;

/**
 * Erreur liée aux contacts. Le message est destiné à l'utilisateur :
 * l'interface peut l'afficher tel quel.
 */
public class ContactException extends RuntimeException {

    public ContactException(String userMessage) {
        super(userMessage);
    }

    public ContactException(String userMessage, Throwable cause) {
        super(userMessage, cause);
    }
}