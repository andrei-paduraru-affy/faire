package com.affytechnologies.faire.service.embedding;

import com.affytechnologies.faire.config.properties.RepositoryIndexProperties.EmbeddingProvider;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingInputType;
import com.affytechnologies.faire.dataaccess.dto.EmbeddingResult;
import java.util.List;

/** A single embedding backend. One implementation is selected by configuration at runtime. */
public interface EmbeddingClient {

  EmbeddingProvider provider();

  List<EmbeddingResult> createEmbeddings(List<String> inputs, EmbeddingInputType inputType);
}
