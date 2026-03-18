package com.saturnx.chatmod.detect;

import com.saturnx.chatmod.config.RuleDefinition;
import com.saturnx.chatmod.tokenize.Token;

import java.util.List;
import java.util.Optional;

public interface Detector {
    Optional<Violation> detect(RuleDefinition rule, String rawMessage, String normalizedMessage, List<Token> tokens);
}
