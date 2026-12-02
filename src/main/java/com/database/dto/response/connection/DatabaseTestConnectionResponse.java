package com.database.dto.response.connection;

public class DatabaseTestConnectionResponse {

  public Boolean isConnected;

  /** Fingerprint of the SSH server's host key when tunnelled (to confirm / store). */
  public String sshHostKey;

  public DatabaseTestConnectionResponse(Boolean isConnected) {
    this.isConnected = isConnected;
  }
}
