package com.bugplatform.core;

import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight session-backed authentication controller for Bug Lens-Ai.
 * Supports login, session check, and clean logout without blocking existing APIs.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private static final String SESSION_USER_KEY = "BUG_LENS_USER_EMAIL";

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody(required = false) Map<String, String> payload,
                                                     HttpSession session) {
        String email = payload != null && payload.get("email") != null ? payload.get("email").trim() : "";
        String password = payload != null && payload.get("password") != null ? payload.get("password") : "";

        if (email.isEmpty() || !email.contains("@") || password.length() < 4) {
            return ResponseEntity.badRequest().body(Map.of(
                    "authenticated", false,
                    "error", "Please enter a valid email address and password (min 4 characters)."
            ));
        }

        session.setAttribute(SESSION_USER_KEY, email);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("authenticated", true);
        response.put("email", email);
        response.put("message", "Access Granted");
        return ResponseEntity.ok(response);
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> currentSession(HttpSession session) {
        Object email = session.getAttribute(SESSION_USER_KEY);
        if (email instanceof String s && !s.isBlank()) {
            return ResponseEntity.ok(Map.of(
                    "authenticated", true,
                    "email", s
            ));
        }
        return ResponseEntity.ok(Map.of("authenticated", false));
    }

    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(HttpSession session) {
        session.invalidate();
        return ResponseEntity.ok(Map.of(
                "authenticated", false,
                "message", "Logged out cleanly"
        ));
    }
}
