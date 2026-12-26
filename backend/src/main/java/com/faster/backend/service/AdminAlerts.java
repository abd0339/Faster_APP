package com.faster.backend.service;

import org.springframework.stereotype.Service;

import com.faster.backend.entity.User;
import com.faster.backend.repository.UserRepository;

import lombok.RequiredArgsConstructor;

/** Tells every admin by email that something needs a person. */
@Service
@RequiredArgsConstructor
public class AdminAlerts {

    private final UserRepository userRepository;
    private final EmailService emailService;

    public void send(String subject, String text) {
        userRepository.findByRole(User.Role.ADMIN).stream()
                .map(User::getEmail)
                .filter(email -> email != null && !email.isBlank())
                .forEach(email -> emailService.sendAdminAlert(email, subject, text));
    }
}
