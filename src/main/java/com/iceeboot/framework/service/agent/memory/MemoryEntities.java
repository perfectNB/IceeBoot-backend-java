package com.iceeboot.framework.service.agent.memory;

import com.iceeboot.common.constant.ResponseMessage;
import com.iceeboot.common.exception.IceeBootException;
import com.iceeboot.framework.model.agent.memory.MemoryData.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class MemoryEntities {
    private MemoryEntities() {}

    static String id(EntityFact fact) {
        String pair = fact.name().length() + ":" + fact.name() + fact.relation();
        return UUID.nameUUIDFromBytes(pair.getBytes(StandardCharsets.UTF_8)).toString();
    }

    static Set<String> aliases(Document data, EntityFact fact) {
        return data.aliases().getOrDefault(id(fact), Set.of());
    }

    static Optional<EntityFact> resolve(Document data, String reference, String relation) {
        var matches = new LinkedHashMap<String,EntityFact>();
        for (var fact : data.entities().values()) {
            if (relation != null && !relation.equals(fact.relation())) continue;
            if (reference.equals(id(fact)) || reference.equals(fact.name()) || aliases(data, fact).contains(reference))
                matches.put(id(fact), fact);
        }
        if (matches.size() > 1) throw new IceeBootException(ResponseMessage.Agent.MEMORY_ENTITY_AMBIGUOUS);
        return matches.values().stream().findFirst();
    }
}
