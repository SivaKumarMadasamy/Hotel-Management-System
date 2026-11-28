package com.hotel.management.config;

import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Makes the non-secret Firebase web configuration available to Thymeleaf views. */
@ControllerAdvice
public class FirebaseViewModelAdvice {
    private final FirebaseAuthSettings firebaseAuthSettings;

    public FirebaseViewModelAdvice(FirebaseAuthSettings firebaseAuthSettings) {
        this.firebaseAuthSettings = firebaseAuthSettings;
    }

    @ModelAttribute
    public void addFirebaseAttributes(Model model) {
        boolean enabled = firebaseAuthSettings.isEnabled();
        model.addAttribute("firebaseAuthEnabled", enabled);
        if (enabled) {
            model.addAttribute("firebaseWebConfig", firebaseAuthSettings.getWebConfig());
        }
    }
}
