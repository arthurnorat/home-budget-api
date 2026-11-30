package com.homebudget.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.cors.DefaultCorsProcessor;

import java.io.IOException;

public class JsonCorsProcessor extends DefaultCorsProcessor {

    // Resolved per request: this processor is created by a BeanPostProcessor, before the ObjectMapper bean exists
    private final ObjectProvider<ObjectMapper> objectMapper;

    public JsonCorsProcessor(ObjectProvider<ObjectMapper> objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected void rejectRequest(ServerHttpResponse response) throws IOException {
        ApiError error = ApiError.of(HttpStatus.FORBIDDEN, "CORS_REQUEST_REJECTED",
                "Cross-origin request not allowed");
        response.setStatusCode(HttpStatus.FORBIDDEN);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getBody().write(objectMapper.getObject().writeValueAsBytes(error));
        response.flush();
    }
}
