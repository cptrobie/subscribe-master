package com.acuity.subscribemaster.subscribe;

/**
 * Thrown when a create or rename would give two active providers the same name. Raised by the
 * up-front check, or by the V14 partial unique index when a concurrent request wins the race.
 * {@code GlobalExceptionHandler} maps it to 409 {@code PROVIDER_NAME_TAKEN}. A deactivated
 * provider's name doesn't count.
 */
public class ProviderNameTakenException extends RuntimeException {
  /**
   * @param name the stripped name that is already taken
   */
  public ProviderNameTakenException(String name) {
    super("An active provider named '" + name + "' already exists.");
  }
}
