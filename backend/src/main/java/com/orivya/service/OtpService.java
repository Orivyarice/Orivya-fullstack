package com.orivya.service;

import com.orivya.entity.OtpVerification;
import com.orivya.repository.OtpRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Random;

/**
 * OtpService — Handles all OTP operations (email sent via Brevo REST API).
 *
 * WHAT CHANGED vs Gmail SMTP version:
 * - Removed: JavaMailSender, SimpleMailMessage, spring-mail
 * - Added: @Value for API key/from email
 * - Changed: sendEmail() uses the Brevo HTTPS API
 *
 * Everything else (generate, verify, resend logic) is IDENTICAL.
 *
 * HOW EMAIL SENDING WORKS (Brevo):
 * 1. You create an API key in your Brevo account
 * 2. This service calls Brevo's HTTPS REST API with that key
 * 3. Brevo delivers the email to your customer
 * No SMTP, no App Passwords, no port issues.
 */
@Service
@Slf4j
public class OtpService {

    // ── CHANGED: Inject OtpRepository directly (no JavaMailSender) ──
    private final OtpRepository otpRepository;

    // ── Email provider config (Brevo REST API) — set as Render env vars ──
    @Value("${mail.api.key}")
    private String mailApiKey;

    @Value("${mail.from.email}")
    private String fromEmail;

    @Value("${mail.from.name}")
    private String fromName;

    private static final String MAIL_API_URL = "https://api.brevo.com/v3/smtp/email";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private static final ObjectMapper JSON = new ObjectMapper();

    // ── Constructor injection ──────────────────────────────────────────────
    public OtpService(OtpRepository otpRepository) {
        this.otpRepository = otpRepository;
    }

    private static final int OTP_EXPIRY_MINUTES = 5;
    private static final int MAX_ATTEMPTS = 3;
    private static final String REGISTRATION_TYPE = "REGISTRATION";
    private static final String LOGIN_TYPE = "LOGIN";
    private static final String PASSWORD_RESET_TYPE = "PASSWORD_RESET"; // NEW

    // ── GENERATE & SEND OTP ───────────────────────────────────────

    /**
     * Generate OTP for registration email verification.
     * Called when user submits registration form.
     */
    public void sendRegistrationOtp(String email, String userName) {
        String otp = generateAndSave(email, REGISTRATION_TYPE);

        // HTML email body — looks professional in Gmail inbox
        String htmlBody = "<div style='font-family:Arial,sans-serif;max-width:500px;margin:0 auto;padding:32px;background:#f9f9f9;border-radius:8px'>"
                +
                "  <div style='text-align:center;margin-bottom:24px'>" +
                "    <h2 style='color:#1a5c2a;font-family:serif;margin:0'>🌾 ORIVYA RICE</h2>" +
                "    <p style='color:#888;margin:4px 0 0'>Sri Lakshmi Ganapati Mini Rice Mill</p>" +
                "  </div>" +
                "  <div style='background:white;padding:24px;border-radius:8px;border:1px solid #e0e0e0'>" +
                "    <p style='color:#333;margin:0 0 16px'>Hello <strong>" + userName + "</strong>,</p>" +
                "    <p style='color:#555;margin:0 0 24px'>Welcome to Orivya Rice! Use the OTP below to verify your email address:</p>"
                +
                "    <div style='background:#f0f7f0;border:2px dashed #1a5c2a;border-radius:8px;padding:20px;text-align:center;margin:0 0 24px'>"
                +
                "      <p style='margin:0 0 8px;color:#888;font-size:13px;text-transform:uppercase;letter-spacing:1px'>Your Verification OTP</p>"
                +
                "      <p style='margin:0;font-size:40px;font-weight:bold;letter-spacing:12px;color:#1a5c2a'>" + otp
                + "</p>" +
                "      <p style='margin:8px 0 0;color:#888;font-size:12px'>Valid for " + OTP_EXPIRY_MINUTES
                + " minutes only</p>" +
                "    </div>" +
                "    <p style='color:#e53e3e;font-size:13px;margin:0'>⚠ Do not share this OTP with anyone. Orivya Rice will never ask for your OTP.</p>"
                +
                "  </div>" +
                "  <p style='color:#aaa;font-size:12px;text-align:center;margin:16px 0 0'>If you did not register, please ignore this email.</p>"
                +
                "</div>";

        String textBody = "Hello " + userName + ",\n\n" +
                "Welcome to Orivya Rice!\n\n" +
                "Your email verification OTP is: " + otp + "\n\n" +
                "Valid for " + OTP_EXPIRY_MINUTES + " minutes. Do not share this OTP.\n\n" +
                "— Orivya Rice Team";

        sendEmail(email, "Orivya Rice — Verify Your Email", textBody, htmlBody);
        log.info("Registration OTP sent via email provider to: {}", email);
    }

    /**
     * Generate OTP for login verification (2-step login).
     * Called after password is verified successfully.
     */
    public void sendLoginOtp(String email, String userName) {
        String otp = generateAndSave(email, LOGIN_TYPE);

        String htmlBody = "<div style='font-family:Arial,sans-serif;max-width:500px;margin:0 auto;padding:32px;background:#f9f9f9;border-radius:8px'>"
                +
                "  <div style='text-align:center;margin-bottom:24px'>" +
                "    <h2 style='color:#1a5c2a;font-family:serif;margin:0'>🌾 ORIVYA RICE</h2>" +
                "    <p style='color:#888;margin:4px 0 0'>Secure Login</p>" +
                "  </div>" +
                "  <div style='background:white;padding:24px;border-radius:8px;border:1px solid #e0e0e0'>" +
                "    <p style='color:#333;margin:0 0 16px'>Hello <strong>" + userName + "</strong>,</p>" +
                "    <p style='color:#555;margin:0 0 24px'>You are logging in to Orivya Rice. Use the OTP below:</p>" +
                "    <div style='background:#f0f7f0;border:2px dashed #1a5c2a;border-radius:8px;padding:20px;text-align:center;margin:0 0 24px'>"
                +
                "      <p style='margin:0 0 8px;color:#888;font-size:13px;text-transform:uppercase;letter-spacing:1px'>Your Login OTP</p>"
                +
                "      <p style='margin:0;font-size:40px;font-weight:bold;letter-spacing:12px;color:#1a5c2a'>" + otp
                + "</p>" +
                "      <p style='margin:8px 0 0;color:#888;font-size:12px'>Valid for " + OTP_EXPIRY_MINUTES
                + " minutes only</p>" +
                "    </div>" +
                "    <p style='color:#e53e3e;font-size:13px;margin:0'>⚠ If you did not try to login, please change your password immediately.</p>"
                +
                "  </div>" +
                "  <p style='color:#aaa;font-size:12px;text-align:center;margin:16px 0 0'>— Orivya Rice Team, Sri Lakshmi Ganapati Mini Rice Mill</p>"
                +
                "</div>";

        String textBody = "Hello " + userName + ",\n\n" +
                "Your Orivya Rice login OTP is: " + otp + "\n\n" +
                "Valid for " + OTP_EXPIRY_MINUTES + " minutes. Do not share this OTP.\n\n" +
                "If you did not try to login, please change your password.\n\n" +
                "— Orivya Rice Team";

        sendEmail(email, "Orivya Rice — Login OTP", textBody, htmlBody);
        log.info("Login OTP sent via email provider to: {}", email);
    }

    // ── VERIFY OTP ────────────────────────────────────────────────
    // UNCHANGED — same logic as before

    public String verifyRegistrationOtp(String email, String enteredOtp) {
        return verifyOtp(email, enteredOtp, REGISTRATION_TYPE);
    }

    public String verifyLoginOtp(String email, String enteredOtp) {
        return verifyOtp(email, enteredOtp, LOGIN_TYPE);
    }

    // ── RESEND OTP ────────────────────────────────────────────────
    // UNCHANGED — same logic as before

    public void resendRegistrationOtp(String email, String userName) {
        otpRepository.deleteByEmailAndType(email, REGISTRATION_TYPE);
        sendRegistrationOtp(email, userName);
    }

    public void resendLoginOtp(String email, String userName) {
        otpRepository.deleteByEmailAndType(email, LOGIN_TYPE);
        sendLoginOtp(email, userName);
    }

    // ── PASSWORD RESET OTP (NEW — reuses existing infrastructure) ──────────────

    /**
     * NEW: Send OTP for forgot-password flow.
     * Reuses existing generateAndSave() and sendEmail() — nothing new needed.
     */
    public void sendPasswordResetOtp(String email, String userName) {
        String otp = generateAndSave(email, PASSWORD_RESET_TYPE);
        String htmlBody = "<div style='font-family:Arial,sans-serif;max-width:500px;margin:0 auto;padding:32px;background:#f9f9f9;border-radius:8px'>"
                +
                "  <div style='text-align:center;margin-bottom:24px'>" +
                "    <h2 style='color:#1a5c2a;font-family:serif;margin:0'>🌾 ORIVYA RICE</h2>" +
                "    <p style='color:#888;margin:4px 0 0'>Password Reset</p>" +
                "  </div>" +
                "  <div style='background:white;padding:24px;border-radius:8px;border:1px solid #e0e0e0'>" +
                "    <p style='color:#333;margin:0 0 16px'>Hello <strong>" + userName + "</strong>,</p>" +
                "    <p style='color:#555;margin:0 0 24px'>We received a password reset request. Use the OTP below:</p>"
                +
                "    <div style='background:#fff8e1;border:2px dashed #c8922a;border-radius:8px;padding:20px;text-align:center;margin:0 0 24px'>"
                +
                "      <p style='margin:0 0 8px;color:#888;font-size:13px;text-transform:uppercase;letter-spacing:1px'>Password Reset OTP</p>"
                +
                "      <p style='margin:0;font-size:40px;font-weight:bold;letter-spacing:12px;color:#c8922a'>" + otp
                + "</p>" +
                "      <p style='margin:8px 0 0;color:#888;font-size:12px'>Valid for " + OTP_EXPIRY_MINUTES
                + " minutes only</p>" +
                "    </div>" +
                "    <p style='color:#e53e3e;font-size:13px;margin:0'>⚠ If you did not request a password reset, please ignore this email. Your password will not change.</p>"
                +
                "  </div>" +
                "  <p style='color:#aaa;font-size:12px;text-align:center;margin:16px 0 0'>— Orivya Rice Team, Sri Lakshmi Ganapati Mini Rice Mill</p>"
                +
                "</div>";
        String textBody = "Hello " + userName + ",\n\n" +
                "Your Orivya Rice password reset OTP is: " + otp + "\n\n" +
                "Valid for " + OTP_EXPIRY_MINUTES + " minutes. Do not share this OTP.\n\n" +
                "If you did not request this, please ignore.\n\n" +
                "— Orivya Rice Team";
        sendEmail(email, "Orivya Rice — Password Reset OTP", textBody, htmlBody);
        log.info("Password reset OTP sent via email provider to: {}", email);
    }

    /**
     * NEW: Verify the password reset OTP.
     * Returns: "VALID" | "INVALID" | "EXPIRED" | "MAX_ATTEMPTS"
     */
    public String verifyPasswordResetOtp(String email, String enteredOtp) {
        return verifyOtp(email, enteredOtp, PASSWORD_RESET_TYPE);
    }

    // ── PRIVATE HELPERS ───────────────────────────────────────────

    /**
     * UNCHANGED — Generate and save OTP to DB.
     */
    private String generateAndSave(String email, String type) {
        otpRepository.deleteByEmailAndType(email, type);

        String otp = String.format("%06d", new Random().nextInt(999999));

        OtpVerification otpRecord = OtpVerification.builder()
                .email(email)
                .otp(otp)
                .type(type)
                .attempts(0)
                .build();
        otpRepository.save(otpRecord);
        return otp;
    }

    /**
     * UNCHANGED — Core OTP verification logic.
     */
    private String verifyOtp(String email, String enteredOtp, String type) {
        Optional<OtpVerification> optRecord = otpRepository.findTopByEmailAndTypeOrderByCreatedAtDesc(email, type);

        if (optRecord.isEmpty()) {
            return "INVALID";
        }

        OtpVerification record = optRecord.get();

        if (record.getAttempts() >= MAX_ATTEMPTS) {
            return "MAX_ATTEMPTS";
        }

        LocalDateTime expiresAt = record.getCreatedAt().plusMinutes(OTP_EXPIRY_MINUTES);
        if (LocalDateTime.now().isAfter(expiresAt)) {
            return "EXPIRED";
        }

        if (!record.getOtp().equals(enteredOtp.trim())) {
            record.setAttempts(record.getAttempts() + 1);
            otpRepository.save(record);
            return "INVALID";
        }

        otpRepository.deleteByEmailAndType(email, type);
        return "VALID";
    }

    /**
     * Sends an email through Brevo's HTTPS REST API (port 443).
     * HTTPS is used on purpose: free Render web services block SMTP ports
     * 25/465/587, so SMTP providers (Gmail etc.) cannot work there.
     *
     * Details are logged; the error shown to the user stays generic.
     */
    protected void sendEmail(String to, String subject, String textBody, String htmlBody) {
        long startMs = System.currentTimeMillis();
        log.info("[Mail] Sending '{}' to {} ...", subject, to);
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sender", Map.of("name", fromName, "email", fromEmail));
            payload.put("to", List.of(Map.of("email", to)));
            payload.put("subject", subject);
            payload.put("htmlContent", htmlBody);
            payload.put("textContent", textBody);

            HttpRequest request = HttpRequest.newBuilder(URI.create(MAIL_API_URL))
                    .timeout(Duration.ofSeconds(20))
                    .header("accept", "application/json")
                    .header("content-type", "application/json")
                    .header("api-key", mailApiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload)))
                    .build();

            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            long elapsed = System.currentTimeMillis() - startMs;

            if (response.statusCode() >= 400) {
                log.error("[Mail] REJECTED status={} body={} ({}ms)",
                        response.statusCode(), response.body(), elapsed);
                throw new RuntimeException("Could not send the email right now (code "
                        + response.statusCode() + "). Please try again in a few minutes.");
            }
            log.info("[Mail] Accepted for {} status={} in {}ms", to, response.statusCode(), elapsed);

        } catch (IOException e) {
            log.error("[Mail] IOException for {}: {}", to, e.getMessage(), e);
            throw new RuntimeException("Could not send the email right now. Please try again.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Email sending was interrupted. Please try again.");
        }
    }
}