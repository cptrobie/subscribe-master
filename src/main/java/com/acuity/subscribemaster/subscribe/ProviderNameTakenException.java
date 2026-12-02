package com.acuity.subscribemaster.subscribe;

public class ProviderNameTakenException extends RuntimeException {
  public ProviderNameTakenException(String name) {
    super("An active provider named '" + name + "' already exists.");
  }
}
