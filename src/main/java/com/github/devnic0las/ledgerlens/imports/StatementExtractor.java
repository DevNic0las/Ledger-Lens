package com.github.devnic0las.ledgerlens.imports;

import java.util.List;

public interface StatementExtractor {
  boolean support(String contentType);
  List<ExtractedLine> extract(byte[] file, String contentType);
}
