package com.NTOUMarketplace.backend.image;

import java.net.*;
import java.net.http.*;
import java.nio.file.Path;
import java.util.*;
import jakarta.servlet.MultipartConfigElement;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.Bean;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.multipart.support.StandardServletMultipartResolver;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import static org.junit.jupiter.api.Assertions.*;

// 只啟動本機 Tomcat 與測試用 MVC，不載入專案服務或資料庫設定。
class MultipartLimitTests {
    @org.springframework.context.annotation.Profile("limits-only")
    @EnableWebMvc
    static class Routes {
        @Bean StandardServletMultipartResolver multipartResolver() { return new StandardServletMultipartResolver(); }
        @Bean Probe probe() { return new Probe(); }
    }

    @RestController
    @org.springframework.context.annotation.Profile("limits-only")
    static class Probe {
        @PostMapping({"/api/reports/attachments", "/api/products/images", "/api/messages/with/2"})
        String upload(MultipartHttpServletRequest request) {
            return Integer.toString(request.getFiles("images").size());
        }
    }

    @Test
    void containerLimitsKnownAndChunkedBodies(@TempDir Path dir) throws Exception {
        var tomcat = new Tomcat();
        tomcat.setBaseDir(dir.toString());
        tomcat.setPort(0);
        tomcat.getConnector().setProperty("address", "127.0.0.1");
        var app = tomcat.addContext("", dir.toString());
        var context = new AnnotationConfigWebApplicationContext();
        context.getEnvironment().setActiveProfiles("limits-only");
        context.register(Routes.class);
        app.addServletContainerInitializer((classes, servletContext) -> {
            context.setServletContext(servletContext);
            context.refresh();
            new ReportUploadConfiguration().reportAttachments(context).onStartup(servletContext);
        }, Set.of());
        var main = Tomcat.addServlet(app, "main", new DispatcherServlet(context));
        main.setMultipartConfigElement(new MultipartConfigElement("", ImageUpload.MAX_BYTES, 6L << 20, 0));
        app.addServletMappingDecoded("/", "main");
        try {
            tomcat.start();
            int port = tomcat.getConnector().getLocalPort();
            int mb = 1024 * 1024;
            for (boolean chunked : List.of(true, false)) {
                assertEquals(200, upload(port, "/api/reports/attachments", chunked, 5*mb, 5*mb, 5*mb));
                assertEquals(413, upload(port, "/api/reports/attachments", chunked, 5*mb, 5*mb, 5*mb, mb));
                for (String path : List.of("/api/messages/with/2", "/api/products/images")) {
                    assertEquals(200, upload(port, path, chunked, 5*mb));
                    assertEquals(413, upload(port, path, chunked, 5*mb + 1));
                    assertEquals(413, upload(port, path, chunked, 4*mb, 2*mb));
                }
            }
        } finally {
            tomcat.stop();
            context.close();
            tomcat.destroy();
        }
    }

    private int upload(int port, String path, boolean chunked, int... sizes) throws Exception {
        var parts = new ArrayList<byte[]>();
        for (int size : sizes) {
            parts.add(("--b\r\nContent-Disposition: form-data; name=\"images\"; filename=\"a.png\"\r\n"
                    + "Content-Type: image/png\r\n\r\n").getBytes());
            parts.add(new byte[size]);
            parts.add("\r\n".getBytes());
        }
        parts.add("--b--\r\n".getBytes());
        var body = HttpRequest.BodyPublishers.ofByteArrays(parts);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(java.time.Duration.ofSeconds(12)).header("Content-Type", "multipart/form-data; boundary=b")
                .POST(chunked ? body : HttpRequest.BodyPublishers.fromPublisher(body,
                        parts.stream().mapToLong(part -> part.length).sum())).build();
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
                .send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
