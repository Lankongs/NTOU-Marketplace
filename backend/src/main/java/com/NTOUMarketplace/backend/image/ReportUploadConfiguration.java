package com.NTOUMarketplace.backend.image;

import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.DispatcherServlet;

@Configuration(proxyBeanMethods = false)
public class ReportUploadConfiguration {
    // 只有此精確路徑使用較大的上限，Tomcat 在讀取分塊串流時就會計算總量。
    @Bean
    ServletRegistrationBean<DispatcherServlet> reportAttachments(WebApplicationContext context) {
        var registration = new ServletRegistrationBean<>(new DispatcherServlet(context), "/api/reports/attachments");
        registration.setName("reportAttachments");
        registration.setMultipartConfig(new MultipartConfigElement("", ImageUpload.MAX_BYTES, 16L * 1024 * 1024, 0));
        return registration;
    }
}
