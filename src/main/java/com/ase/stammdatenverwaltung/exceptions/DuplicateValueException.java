package com.ase.stammdatenverwaltung.exceptions;

/** A value has to be unique, but another user already has it. */
public class DuplicateValueException extends InvalidInputException {

  /**
   * Creates the exception.
   *
   * @param message explains to the client which value is taken
   */
  public DuplicateValueException(String message) {
    super(message);
  }
}
