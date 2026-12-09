package com.affytechnologies.faire.dataaccess.dto;

/**
 * Whether a text is being embedded for storage or for querying. Some providers (Voyage) produce
 * measurably better retrieval when told which side of the comparison a text belongs to; providers
 * without the distinction (OpenAI) ignore it.
 */
public enum EmbeddingInputType {
  DOCUMENT("document"),
  QUERY("query");

  private final String value;

  EmbeddingInputType(String value) {
    this.value = value;
  }

  public String value() {
    return value;
  }
}
