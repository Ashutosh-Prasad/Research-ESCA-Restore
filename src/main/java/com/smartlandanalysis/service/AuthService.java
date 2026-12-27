package com.smartlandanalysis.service;

import com.smartlandanalysis.dto.UserResponseDTO;
import com.smartlandanalysis.entity.User;
import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.repository.UserRepository;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * AuthService — handles user registration and login.
 *
 * Passwords are hashed with BCrypt before persistence.
 * JWT token generation is marked as a future enhancement
 * (currently returns user profile on successful login).
 */
@Service
public class AuthService {

    private final UserRepository        userRepository;
    private final BCryptPasswordEncoder passwordEncoder;

    public AuthService(UserRepository userRepository) {
        this.userRepository  = userRepository;
        this.passwordEncoder = new BCryptPasswordEncoder();
    }

    // ─── Register ─────────────────────────────────────────────────────────────

    public UserResponseDTO register(User user) {

        if (user.getEmail() == null || user.getEmail().isBlank())
            throw new CustomException("Email is required.");
        if (user.getPassword() == null || user.getPassword().length() < 6)
            throw new CustomException("Password must be at least 6 characters.");

        if (userRepository.findByEmail(user.getEmail()).isPresent())
            throw new CustomException("Email already registered: " + user.getEmail());

        user.setPassword(passwordEncoder.encode(user.getPassword()));

        // Self-registration must never allow arbitrary role assignment.
        user.setRole("USER");

        User saved = userRepository.save(user);
        return toDTO(saved);
    }

    // ─── Login ────────────────────────────────────────────────────────────────

    public UserResponseDTO login(String email, String password) {

        if (email == null || email.isBlank())
            throw new CustomException("Email is required.");
        if (password == null || password.isBlank())
            throw new CustomException("Password is required.");

        Optional<User> optional = userRepository.findByEmail(email);

        if (optional.isEmpty())
            throw new CustomException("No account found for email: " + email);

        User user = optional.get();

        if (!passwordEncoder.matches(password, user.getPassword()))
            throw new CustomException("Incorrect password.");

        return toDTO(user);
    }

    // ─── Mapping ──────────────────────────────────────────────────────────────

    private UserResponseDTO toDTO(User user) {
        String token = JwtUtil.generateToken(user.getId(), user.getEmail());
        long expiresIn = 600;  // 10 minutes in seconds
        return new UserResponseDTO(
                user.getId(), user.getName(),
                user.getEmail(), user.getRole(), token, expiresIn);
    }
}
