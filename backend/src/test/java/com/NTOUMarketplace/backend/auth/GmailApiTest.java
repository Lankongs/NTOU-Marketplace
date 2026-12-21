package com.NTOUMarketplace.backend.auth;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GmailApiTest {
    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final GmailApi api = new GmailApi(builder.build(), "id", "secret", "refresh");

    @Test void sendsWithBearerToken() {
        server.expect(requestTo("https://oauth2.googleapis.com/token"))
            .andRespond(withSuccess("{\"access_token\":\"test\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://gmail.googleapis.com/gmail/v1/users/me/messages/send"))
            .andExpect(header("Authorization","Bearer test"))
            .andExpect(jsonPath("$.raw").isNotEmpty())
            .andRespond(withSuccess("{\"id\":\"accepted\"}", MediaType.APPLICATION_JSON));
        var msg = new SimpleMailMessage();
        msg.setFrom("sender@example.org");
        msg.setTo("test@mail.ntou.edu.tw");
        msg.setSubject("註冊驗證碼");
        msg.setText("測試 123456");
        api.send(msg);
        server.verify();
    }

    @Test void rejectsFailedRefresh() {
        server.expect(requestTo("https://oauth2.googleapis.com/token")).andRespond(withBadRequest());
        assertThrows(MailSendException.class, () -> api.send(new SimpleMailMessage()));
        server.verify();
    }

    @Test void partialConfigurationDoesNotUseSmtp() {
        var partial = new GmailApi(builder.build(), "id", "", "");
        assertTrue(partial.enabled());
        assertFalse(partial.ready());
    }
}
