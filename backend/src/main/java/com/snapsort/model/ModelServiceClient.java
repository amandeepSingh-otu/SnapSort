package com.snapsort.model;

import com.snapsort.config.AppProperties;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** Calls the Python model service (/extract and /embed). Failures become {@link ModelServiceException}. */
@Component
public class ModelServiceClient {

    private final RestClient http;

    public ModelServiceClient(RestClient.Builder builder, AppProperties props) {
        var cfg = props.modelService();
        // HTTP/1.1: the JDK client otherwise tries an h2c upgrade, and uvicorn then drops the POST body
        var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(cfg.connectTimeout())
                .build());
        requestFactory.setReadTimeout(cfg.readTimeout());
        this.http = builder.baseUrl(cfg.url())
                .requestFactory(requestFactory)
                .defaultStatusHandler(HttpStatusCode::isError, (req, res) -> {
                    String body = new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8);
                    throw new ModelServiceException("Model service returned " + res.getStatusCode().value()
                            + (body.isBlank() ? "" : ": " + abbreviate(body, 300)));
                })
                .build();
    }

    public ExtractResponse extract(byte[] image, String filename) {
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("file", new ByteArrayResource(image) {
            @Override
            public String getFilename() {
                return filename == null || filename.isBlank() ? "receipt.jpg" : filename;
            }
        });
        var response = call("/extract", () -> http.post().uri("/extract")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(form)
                .retrieve()
                .body(ExtractResponse.class));
        if (response.receipt() == null) {
            throw new ModelServiceException("Model service returned no receipt");
        }
        return response;
    }

    public EmbedResponse embed(List<String> texts) {
        var response = call("/embed", () -> http.post().uri("/embed")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("texts", texts))
                .retrieve()
                .body(EmbedResponse.class));
        if (response.vectors() == null || response.vectors().size() != texts.size()) {
            throw new ModelServiceException("Model service returned the wrong number of vectors");
        }
        return response;
    }

    private static <T> T call(String path, java.util.function.Supplier<T> request) {
        try {
            T result = request.get();
            if (result == null) {
                throw new ModelServiceException("Empty response from model service " + path);
            }
            return result;
        } catch (ResourceAccessException e) {
            throw new ModelServiceException("Can't reach the model service (" + path + "): " + e.getMessage(), e);
        }
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
