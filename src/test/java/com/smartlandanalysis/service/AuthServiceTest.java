package com.smartlandanalysis.service;

import com.smartlandanalysis.entity.User;
import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    @Test
    void registerForcesRoleToUser() {
        UserRepository userRepository = mock(UserRepository.class);
        AuthService authService = new AuthService(userRepository);

        when(userRepository.findByEmail("a@b.com")).thenReturn(Optional.empty());
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            return inv.getArgument(0);
        });

        User input = new User();
        input.setName("A");
        input.setEmail("a@b.com");
        input.setPassword("secret1");
        input.setRole("ADMIN");

        var dto = authService.register(input);

        assertEquals("USER", dto.getRole());
        assertNotNull(dto.getEmail());
    }

    @Test
    void loginValidatesInputs() {
        UserRepository userRepository = mock(UserRepository.class);
        AuthService authService = new AuthService(userRepository);

        assertThrows(CustomException.class, () -> authService.login(null, "x"));
        assertThrows(CustomException.class, () -> authService.login("a@b.com", null));
    }
}
