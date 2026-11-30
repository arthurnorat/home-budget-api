package com.homebudget.exception;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.valves.ErrorReportValve;
import org.apache.coyote.ActionCode;
import org.springframework.http.HttpStatus;

import java.io.IOException;
import java.io.Writer;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

// Writes the errors Tomcat answers by itself, before Spring sees the request (for example a URL it cannot parse).
// Tomcat creates this valve, not Spring, so nothing can be injected into it.
public class JsonErrorReportValve extends ErrorReportValve {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    @Override
    protected void report(Request request, Response response, Throwable throwable) {
        int statusCode = response.getStatus();
        // Same guards as the parent class: only errors, only once, and only if nothing was written yet
        if (statusCode < 400 || response.getContentWritten() > 0 || !response.setErrorReported()) {
            return;
        }
        AtomicBoolean ioAllowed = new AtomicBoolean(true);
        response.getCoyoteResponse().action(ActionCode.IS_IO_ALLOWED, ioAllowed);
        if (!ioAllowed.get()) {
            return;
        }

        HttpStatus status = HttpStatus.resolve(statusCode);
        ApiError error = status != null
                ? ApiError.of(status)
                : new ApiError(statusCode, "HTTP_" + statusCode, "HTTP error", Map.of());
        try {
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            Writer writer = response.getReporter();
            if (writer != null) {
                writer.write(OBJECT_MAPPER.writeValueAsString(error));
                response.finishResponse();
            }
        } catch (IOException | IllegalStateException e) {
            // The client may already be gone; the status line was sent, only the body is lost
            containerLog.warn("Could not write the JSON error body for status " + statusCode, e);
        }
    }
}
