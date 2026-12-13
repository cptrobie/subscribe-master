package com.acuity.subscribemaster.error;

import com.acuity.subscribemaster.auth.*;
import com.acuity.subscribemaster.idempotency.IdempotencyKeyMismatchException;
import com.acuity.subscribemaster.idempotency.IdempotentReplayCorruptedException;
import com.acuity.subscribemaster.idempotency.InvalidIdempotencyKeyException;
import com.acuity.subscribemaster.subscribe.InvalidSubscriptionIdentityException;
import com.acuity.subscribemaster.subscribe.ProviderNameTakenException;
import com.acuity.subscribemaster.support.EntityNotFoundException;
import com.acuity.subscribemaster.support.InvalidStateTransitionException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;

/**
 * Global exception handling (NFR-02): maps application and Spring MVC exceptions to an HTTP status
 * and an {@link ApiError} body with a stable {@link ErrorCode}. Any exception without a specific
 * handler falls through to {@link #handleUnexpected}, which logs it with its stack trace and
 * returns a generic 500 message rather than the exception's own.
 *
 * <p>A denied {@code @PreAuthorize} check (FR-06) throws {@link AccessDeniedException} inside the
 * controller call, so it reaches this class rather than Spring Security's filters. {@link
 * #handleAccessDenied} turns it into a 403 {@code ACCESS_DENIED}; without it, the denial would fall
 * through to the 500.
 *
 * <p>Spring MVC's client errors each have their own handler: no matching route (404 {@code
 * ROUTE_NOT_FOUND}), a method the endpoint doesn't map (405 {@code METHOD_NOT_ALLOWED}), an
 * unsupported {@code Content-Type} (415 {@code UNSUPPORTED_MEDIA_TYPE}) and an {@code Accept} the
 * endpoint can't satisfy (406 {@code NOT_ACCEPTABLE}). The last three log at WARN without a stack
 * trace, since they're the client's mistake, not a server fault. Only unexpected exceptions reach
 * the catch-all and log at ERROR.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  // NOTE: Since this is a generic Exception class, we use the ex.message
  // to provide some contextual details on what actually wasn't found
  @ExceptionHandler(EntityNotFoundException.class)
  public ResponseEntity<ApiError> handleEntityNotFound(
      EntityNotFoundException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, ex.getMessage(), request.getRequestURI());
    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(body);
  }

  @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
  public ResponseEntity<ApiError> handleOptimisticLockConflict(
      ObjectOptimisticLockingFailureException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.CONFLICT,
            ErrorCode.CONCURRENT_MODIFICATION,
            "This record was modified by another request. Refresh and try again.",
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
  }

  @ExceptionHandler(InvalidSubscriptionIdentityException.class)
  public ResponseEntity<ApiError> handleInvalidSubscriptionIdentity(
      InvalidSubscriptionIdentityException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.BAD_REQUEST,
            ErrorCode.INVALID_SUBSCRIPTION_IDENTITY,
            ex.getMessage(),
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
  }

  @ExceptionHandler(InvalidStateTransitionException.class)
  public ResponseEntity<ApiError> handleInvalidStateTransition(
      InvalidStateTransitionException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.CONFLICT,
            ErrorCode.INVALID_STATE_TRANSITION,
            ex.getMessage(),
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
  }

  @ExceptionHandler(AccountAlreadyExistsException.class)
  public ResponseEntity<ApiError> handleAlreadyExists(
      AccountAlreadyExistsException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.CONFLICT,
            ErrorCode.ACCOUNT_ALREADY_EXISTS,
            "Email already registered",
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
  }

  @ExceptionHandler(ProviderNameTakenException.class)
  public ResponseEntity<ApiError> handleProviderNameTaken(
      ProviderNameTakenException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.CONFLICT,
            ErrorCode.PROVIDER_NAME_TAKEN,
            ex.getMessage(),
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
  }

  @ExceptionHandler(InvalidCredentialsException.class)
  public ResponseEntity<ApiError> handleInvalidCredentials(
      InvalidCredentialsException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.UNAUTHORIZED,
            ErrorCode.INVALID_CREDENTIALS,
            "Invalid email or password",
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(body);
  }

  @ExceptionHandler(EmailNotVerifiedException.class)
  public ResponseEntity<ApiError> handleUnverifiedAccount(
      EmailNotVerifiedException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.FORBIDDEN,
            ErrorCode.EMAIL_NOT_VERIFIED,
            "Email address not verified",
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.FORBIDDEN).body(body);
  }

  @ExceptionHandler(EmailAlreadyVerifiedException.class)
  public ResponseEntity<ApiError> handleEmailAlreadyVerified(
      EmailAlreadyVerifiedException ex, HttpServletRequest request) {
    return body(HttpStatus.CONFLICT, ErrorCode.EMAIL_ALREADY_VERIFIED, ex.getMessage(), request);
  }

  @ExceptionHandler(InvalidVerificationTokenException.class)
  public ResponseEntity<ApiError> handleInvalidVerificationToken(
      InvalidVerificationTokenException ex, HttpServletRequest request) {
    return body(
        HttpStatus.BAD_REQUEST, ErrorCode.INVALID_VERIFICATION_TOKEN, ex.getMessage(), request);
  }

  @ExceptionHandler(VerificationTokenExpiredException.class)
  public ResponseEntity<ApiError> handleExpiredVerificationToken(
      VerificationTokenExpiredException ex, HttpServletRequest request) {
    return body(
        HttpStatus.BAD_REQUEST, ErrorCode.VERIFICATION_TOKEN_EXPIRED, ex.getMessage(), request);
  }

  @ExceptionHandler(VerificationResendLimitException.class)
  public ResponseEntity<ApiError> handleVerificationResendLimit(
      VerificationResendLimitException ex, HttpServletRequest request) {
    return body(
        HttpStatus.TOO_MANY_REQUESTS,
        ErrorCode.VERIFICATION_RESEND_LIMIT,
        ex.getMessage(),
        request);
  }

  @ExceptionHandler(InvalidIdempotencyKeyException.class)
  public ResponseEntity<ApiError> handleInvalidIdempotencyKey(
      InvalidIdempotencyKeyException ex, HttpServletRequest request) {
    return body(HttpStatus.BAD_REQUEST, ErrorCode.MALFORMED_REQUEST, ex.getMessage(), request);
  }

  @ExceptionHandler(IdempotencyKeyMismatchException.class)
  public ResponseEntity<ApiError> handleIdempotencyKeyMismatch(
      IdempotencyKeyMismatchException ex, HttpServletRequest request) {
    return body(
        HttpStatus.UNPROCESSABLE_CONTENT,
        ErrorCode.IDEMPOTENCY_KEY_MISMATCH,
        ex.getMessage(),
        request);
  }

  @ExceptionHandler(AccountLockedException.class)
  public ResponseEntity<ApiError> handleLockedAccount(
      AccountLockedException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.TOO_MANY_REQUESTS,
            ErrorCode.ACCOUNT_LOCKED,
            "Account locked due to too many failed login attempts",
            request.getRequestURI());
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(body);
  }

  @ExceptionHandler(IdempotentReplayCorruptedException.class)
  public ResponseEntity<ApiError> handleUnreadableStoredResponse(
      IdempotentReplayCorruptedException ex, HttpServletRequest request) {
    ApiError body =
        ApiError.of(
            HttpStatus.INTERNAL_SERVER_ERROR,
            ErrorCode.INTERNAL_ERROR,
            ex.getMessage(),
            request.getRequestURI());
    return ResponseEntity.internalServerError().body(body);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ApiError> handleValidation(
      MethodArgumentNotValidException ex, HttpServletRequest request) {
    List<ApiError.FieldError> fieldErrors =
        ex.getBindingResult().getFieldErrors().stream()
            .map(fe -> new ApiError.FieldError(fe.getField(), fe.getDefaultMessage()))
            .toList();
    ApiError body =
        ApiError.of(
            HttpStatus.BAD_REQUEST,
            ErrorCode.VALIDATION_FAILED,
            "Request validation failed",
            request.getRequestURI(),
            fieldErrors);
    return ResponseEntity.badRequest().body(body);
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<ApiError> handleTypeMismatch(
      MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
    return body(
        HttpStatus.BAD_REQUEST,
        ErrorCode.MALFORMED_REQUEST,
        "Invalid value for parameter '" + ex.getName() + "'",
        request);
  }

  @ExceptionHandler(MissingServletRequestParameterException.class)
  public ResponseEntity<ApiError> handleMissingParameter(
      MissingServletRequestParameterException ex, HttpServletRequest request) {
    return body(
        HttpStatus.BAD_REQUEST,
        ErrorCode.MALFORMED_REQUEST,
        "Missing required parameter '" + ex.getParameterName() + "'",
        request);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<ApiError> handleUnreadable(HttpServletRequest request) {
    return body(
        HttpStatus.BAD_REQUEST,
        ErrorCode.MALFORMED_REQUEST,
        "Request body is missing or not valid JSON.",
        request);
  }

  /**
   * Returns 404 {@code ROUTE_NOT_FOUND} when no endpoint matches the request's path, for example
   * {@code /api/v1/nonsense} or {@code PUT /api/v1/subscribe/} with the id left out. Bad input to
   * an endpoint that does exist, such as malformed JSON or a path variable that isn't a UUID, is
   * handled elsewhere and stays 400 {@code MALFORMED_REQUEST}. {@code ROUTE_NOT_FOUND} is kept
   * separate from {@code NOT_FOUND}, which means the endpoint exists but the record doesn't.
   *
   * <p>This handler is reached only because {@code spring.web.resources.add-mappings} is {@code
   * false}; otherwise the static-resource handler would claim unmatched paths. Security runs before
   * routing, so a request without a token to a path outside the public prefixes gets a 401 and
   * never reaches this handler, whether the path exists or not.
   */
  @ExceptionHandler(NoHandlerFoundException.class)
  public ResponseEntity<ApiError> handleNoHandlerFound(HttpServletRequest request) {
    return body(
        HttpStatus.NOT_FOUND,
        ErrorCode.ROUTE_NOT_FOUND,
        "No matching route for this request.",
        request);
  }

  /**
   * Returns 405 {@code METHOD_NOT_ALLOWED} when the path matches an endpoint but not with this HTTP
   * method; the {@code Allow} header lists the methods it does support. Logged at WARN without a
   * stack trace, since it's a client error.
   */
  @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
  public ResponseEntity<ApiError> handleMethodNotSupported(
      HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
    logger.warn("method {} not supported on {}", request.getMethod(), request.getRequestURI());
    return body(
        HttpStatus.METHOD_NOT_ALLOWED,
        ErrorCode.METHOD_NOT_ALLOWED,
        "HTTP method " + request.getMethod() + " is not supported for this endpoint.",
        request,
        ex.getHeaders());
  }

  /**
   * Returns 415 {@code UNSUPPORTED_MEDIA_TYPE} when the request body's {@code Content-Type} is
   * missing or one the endpoint doesn't consume; the {@code Accept} header lists the types it does.
   * Logged at WARN without a stack trace, since it's a client error.
   */
  @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
  public ResponseEntity<ApiError> handleMediaTypeNotSupported(
      HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
    logger.warn(
        "unsupported content type {} on {} {}",
        request.getContentType(),
        request.getMethod(),
        request.getRequestURI());
    return body(
        HttpStatus.UNSUPPORTED_MEDIA_TYPE,
        ErrorCode.UNSUPPORTED_MEDIA_TYPE,
        ex.getContentType() == null
            ? "Content-Type header is missing; use application/json."
            : "Content-Type " + ex.getContentType() + " is not supported; use application/json.",
        request,
        ex.getHeaders());
  }

  /**
   * Returns 406 {@code NOT_ACCEPTABLE} when the request's {@code Accept} header rules out every
   * type the endpoint produces (in practice, anything that excludes {@code application/json}).
   * Logged at WARN without a stack trace, since it's a client error.
   *
   * <p><b>The body is still an {@link ApiError}, with its content type forced to JSON.</b> The
   * client has said it won't accept JSON, so a normal response would fail content negotiation a
   * second time, inside this handler. Setting a concrete {@code Content-Type} on the response makes
   * Spring write it with that type and skip matching against {@code Accept}. That keeps every error
   * the same shape, at the cost of sending a type the client didn't ask for; a client that can't
   * read it still gets the 406 status. The alternative, a 406 with no body, was rejected because it
   * would make this the one error without a {@code code}.
   */
  @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
  public ResponseEntity<ApiError> handleMediaTypeNotAcceptable(HttpServletRequest request) {
    logger.warn(
        "unacceptable Accept {} on {} {}",
        request.getHeader(HttpHeaders.ACCEPT),
        request.getMethod(),
        request.getRequestURI());
    return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE)
        .contentType(MediaType.APPLICATION_JSON)
        .body(
            ApiError.of(
                HttpStatus.NOT_ACCEPTABLE,
                ErrorCode.NOT_ACCEPTABLE,
                "This endpoint only produces application/json.",
                request.getRequestURI()));
  }

  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<ApiError> handleAccessDenied(HttpServletRequest request) {
    logger.info("access denied on {} {}", request.getMethod(), request.getRequestURI());
    return body(
        HttpStatus.FORBIDDEN,
        ErrorCode.ACCESS_DENIED,
        "You do not have permission to perform this action.",
        request);
  }

  private static ResponseEntity<ApiError> body(
      HttpStatus status, ErrorCode code, String message, HttpServletRequest request) {
    return body(status, code, message, request, HttpHeaders.EMPTY);
  }

  private static ResponseEntity<ApiError> body(
      HttpStatus status,
      ErrorCode code,
      String message,
      HttpServletRequest request,
      HttpHeaders headers) {
    return ResponseEntity.status(status)
        .headers(headers)
        .body(ApiError.of(status, code, message, request.getRequestURI()));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ApiError> handleUnexpected(Exception ex, HttpServletRequest request) {
    logger.error("unhandled exception on {} {}", request.getMethod(), request.getRequestURI(), ex);

    return body(
        HttpStatus.INTERNAL_SERVER_ERROR,
        ErrorCode.INTERNAL_ERROR,
        "An unexpected error occurred. If it persists, contact support.",
        request);
  }
}
