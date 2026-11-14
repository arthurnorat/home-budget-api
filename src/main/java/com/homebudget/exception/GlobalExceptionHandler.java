package com.homebudget.exception;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.homebudget.expense.ExpenseNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

// Turns every failure into the same JSON body (ApiError).
// The base class already knows which HTTP status each Spring MVC exception deserves (400, 405, 415...);
// this class keeps those statuses and only replaces the body, besides mapping the domain exceptions.
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // ---- Domain exceptions ----

    @ExceptionHandler(ExpenseNotFoundException.class)
    public ResponseEntity<ApiError> handleExpenseNotFound(ExpenseNotFoundException ex) {
        return respond(ApiError.of(HttpStatus.NOT_FOUND, "EXPENSE_NOT_FOUND", ex.getMessage()));
    }

    @ExceptionHandler(PersistenceException.class)
    public ResponseEntity<ApiError> handlePersistence(PersistenceException ex) {
        log.error("Data store failure", ex);
        return respond(ApiError.of(HttpStatus.SERVICE_UNAVAILABLE, "DATA_STORE_UNAVAILABLE", "Data store unavailable"));
    }

    // Anything nobody else handled is a bug: log the details, answer without them
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception ex) {
        log.error("Unexpected error", ex);
        return respond(ApiError.of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Unexpected server error"));
    }

    // ---- Spring MVC exceptions that deserve more detail than the fallback ----

    // A field broke a Bean Validation rule (@NotBlank, @Positive...). Spring would answer 400; the API uses 422
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // TreeMap keeps the fields in alphabetical order, so the same request always gets the same body
        Map<String, String> errors = new TreeMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errors.merge(error.getField(), String.valueOf(error.getDefaultMessage()), (a, b) -> a + "; " + b);
        }
        ApiError body = ApiError.of(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                "One or more fields are invalid", errors);
        return handleExceptionInternal(ex, body, headers, HttpStatus.UNPROCESSABLE_ENTITY, request);
    }

    // The body could not be turned into the request DTO: missing, malformed JSON, or a value of the wrong type
    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(
            HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ApiError body = ApiError.of(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_BODY",
                "Request body is missing or malformed");

        // When Jackson knows which field has the wrong type, name it
        if (ex.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
            String field = mismatch.getPath().stream()
                    .map(JsonMappingException.Reference::getFieldName)
                    .filter(name -> name != null)
                    .collect(Collectors.joining("."));
            if (!field.isEmpty()) {
                body = ApiError.of(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_BODY",
                        "Request body has a field with an invalid value",
                        Map.of(field, describeExpected(mismatch.getTargetType())));
            }
        }
        return handleExceptionInternal(ex, body, headers, HttpStatus.BAD_REQUEST, request);
    }

    // A path variable or query parameter could not be converted: an id that is not a UUID, a month that is not yyyy-MM
    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ApiError body = ApiError.of(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "A request parameter has an invalid value");
        if (ex instanceof MethodArgumentTypeMismatchException mismatch) {
            body = ApiError.of(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "A request parameter has an invalid value",
                    Map.of(mismatch.getName(), describeExpected(mismatch.getRequiredType())));
        }
        return handleExceptionInternal(ex, body, headers, HttpStatus.BAD_REQUEST, request);
    }

    // No controller answers this path. The code tells it apart from EXPENSE_NOT_FOUND, which is also a 404
    @Override
    protected ResponseEntity<Object> handleNoResourceFoundException(
            NoResourceFoundException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ApiError body = ApiError.of(HttpStatus.NOT_FOUND, "ROUTE_NOT_FOUND", "No endpoint at this path");
        return handleExceptionInternal(ex, body, headers, HttpStatus.NOT_FOUND, request);
    }

    // ---- Fallback: every exception handled by the base class ends up here ----

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception ex, Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        HttpStatus status = HttpStatus.valueOf(statusCode.value());
        if (status.is5xxServerError()) {
            log.error("Request failed with status {}", status.value(), ex);
        }
        // The base class would send a Problem Details body; replace it unless a method above already built ours
        ApiError error = body instanceof ApiError apiError ? apiError : ApiError.of(status);

        // Keep the headers Spring prepared (for example Allow on a 405) and always answer in JSON
        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.putAll(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_JSON);
        return super.handleExceptionInternal(ex, error, responseHeaders, statusCode, request);
    }

    private static ResponseEntity<ApiError> respond(ApiError error) {
        return ResponseEntity.status(error.status()).contentType(MediaType.APPLICATION_JSON).body(error);
    }

    // Describes what was expected without echoing internal class names or parser messages
    private static String describeExpected(Class<?> type) {
        if (type == null) {
            return "has an invalid value";
        }
        if (type.isEnum()) {
            return "must be one of: " + Arrays.stream(type.getEnumConstants())
                    .map(String::valueOf)
                    .collect(Collectors.joining(", "));
        }
        if (type == UUID.class) {
            return "must be a UUID";
        }
        if (type == YearMonth.class) {
            return "must be a month in the format yyyy-MM";
        }
        if (type == LocalDate.class) {
            return "must be a date in the format YYYY-MM-DD";
        }
        if (type == Integer.class || type == int.class) {
            return "must be an integer";
        }
        return "has an invalid value";
    }
}
