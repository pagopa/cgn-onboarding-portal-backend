package it.gov.pagopa.cgn.portal.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EycaImageSizeReaderTest {

    private static final String IMAGE_URL = "https://cdn.example.org/profileimages/image-1.jpg";

    private MockRestServiceServer server;
    private EycaImageSizeReader reader;

    @BeforeEach
    void setUp() {
        RestTemplate restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        reader = new EycaImageSizeReader(restTemplate);
    }

    @Test
    void contentLength_readsTheHeaderWithAHeadRequest() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentLength(81_929L);
        server.expect(requestTo(IMAGE_URL)).andExpect(method(HttpMethod.HEAD)).andRespond(withSuccess().headers(headers));

        assertEquals(OptionalLong.of(81_929L), reader.contentLength(IMAGE_URL));
        server.verify();
    }

    @Test
    void contentLength_isEmptyWithoutTheHeader() {
        server.expect(requestTo(IMAGE_URL)).andExpect(method(HttpMethod.HEAD)).andRespond(withSuccess());

        assertEquals(OptionalLong.empty(), reader.contentLength(IMAGE_URL));
    }

    @Test
    void contentLength_isEmptyWhenTheImageIsNotFound() {
        server.expect(requestTo(IMAGE_URL)).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertEquals(OptionalLong.empty(), reader.contentLength(IMAGE_URL));
    }

    @Test
    void contentLength_isEmptyOnANetworkError() {
        server.expect(requestTo(IMAGE_URL)).andRespond(withException(new IOException("connection refused")));

        assertEquals(OptionalLong.empty(), reader.contentLength(IMAGE_URL));
    }

    @Test
    void contentLength_isEmptyForAnInvalidUrl() {
        assertEquals(OptionalLong.empty(), reader.contentLength("https://cdn example.org/image.jpg"));
    }

    @Test
    void contentLength_isEmptyForARelativeUrl() {
        EycaImageSizeReader readerWithTimeouts = new EycaImageSizeReader(new RestTemplateBuilder());

        assertEquals(OptionalLong.empty(), readerWithTimeouts.contentLength("image-1.jpg"));
    }
}
