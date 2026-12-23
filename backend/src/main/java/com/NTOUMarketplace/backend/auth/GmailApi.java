package com.NTOUMarketplace.backend.auth;

import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
final class GmailApi {
    private final RestClient client;
    private final String id, secret, refresh;

    @org.springframework.beans.factory.annotation.Autowired
    GmailApi(@Value("${GMAIL_CLIENT_ID:}") String id,
             @Value("${GMAIL_CLIENT_SECRET:}") String secret,
             @Value("${GMAIL_REFRESH_TOKEN:}") String refresh) {
        this(http(), id, secret, refresh);
    }

    private static RestClient http() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(factory).build();
    }

    GmailApi(RestClient client, String id, String secret, String refresh) {
        this.client = client;
        this.id = id;
        this.secret = secret;
        this.refresh = refresh;
    }

    boolean enabled() {
        return !id.isBlank() || !secret.isBlank() || !refresh.isBlank();
    }

    boolean ready() {
        return !id.isBlank() && !secret.isBlank() && !refresh.isBlank();
    }

    void send(SimpleMailMessage message) {
        var form = new LinkedMultiValueMap<String,String>();
        form.add("client_id", id);
        form.add("client_secret", secret);
        form.add("refresh_token", refresh);
        form.add("grant_type", "refresh_token");
        try {
            var token = client.post().uri("https://oauth2.googleapis.com/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .retrieve().body(Map.class);
            if (token == null || !(token.get("access_token") instanceof String access) || access.isBlank())
                throw new MailSendException("Missing Gmail access token");
            var mime = new MimeMessage(Session.getInstance(new Properties()));
            mime.setFrom(new InternetAddress(message.getFrom(), true));
            mime.setRecipient(jakarta.mail.Message.RecipientType.TO, new InternetAddress(message.getTo()[0], true));
            mime.setSubject(message.getSubject(), "UTF-8");
            mime.setText(message.getText(), "UTF-8");
            var bytes = new ByteArrayOutputStream();
            mime.writeTo(bytes);
            var raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
            var result = client.post().uri("https://gmail.googleapis.com/gmail/v1/users/me/messages/send")
                .headers(h -> h.setBearerAuth(access)).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("raw", raw)).retrieve().body(Map.class);
            if (result == null || !(result.get("id") instanceof String sent) || sent.isBlank())
                throw new MailSendException("Gmail did not confirm delivery request");
        } catch (MessagingException | IOException | RestClientException ex) {
            throw new MailSendException("Gmail API request failed");
        }
    }
}
