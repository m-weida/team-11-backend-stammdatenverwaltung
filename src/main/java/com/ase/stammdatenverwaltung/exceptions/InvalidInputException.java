package com.ase.stammdatenverwaltung.exceptions;

/**
 * A value from the client is not acceptable. The message is shown to the client.
 *
 * <p>A plain IllegalArgumentException is not enough for this, because libraries throw it for bugs
 * as well.
 */
public class InvalidInputException extends IllegalArgumentException {

  /**
   * Creates the exception.
   *
   * @param message explains to the client what is wrong
   */
  public InvalidInputException(String message) {
    super(message);
  }
}
