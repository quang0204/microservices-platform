package com.quang.identity_service.configuration;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

@Component
@Slf4j
public class GotenbergConverter {

    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Value("${gotenberg.base-url}")
    private String baseUrl;

    /**
     * @param docxBytes nội dung file docx đã điền dữ liệu (từ DocxFiller)
     * @param fileName  tên file gửi cho Gotenberg, bắt buộc có đuôi .docx
     * @return bytes của file PDF
     */
    public byte[] convertToPdfBytes(byte[] docxBytes, String fileName) throws Exception {
        String boundary = "----gotenberg-" + UUID.randomUUID();

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"files\"; filename=\"" + fileName + "\"\r\n"
                + "Content-Type: " + DOCX_CONTENT_TYPE + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(docxBytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/forms/libreoffice/convert"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .timeout(Duration.ofSeconds(90))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();

        HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());

        if (response.statusCode() / 100 != 2) {
            String error = new String(response.body(), StandardCharsets.UTF_8);
            throw new IllegalStateException("Gotenberg convert thất bại, status="
                    + response.statusCode() + ", body=" + error);
        }
        log.info("Convert thành công qua Gotenberg: {} ({} bytes -> {} bytes)",
                fileName, docxBytes.length, response.body().length);
        return response.body();
    }
}