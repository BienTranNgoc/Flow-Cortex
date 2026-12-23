package com.flowcortex.chat.personal;

import com.flowcortex.chat.api.MemberMemory;
import com.flowcortex.chat.api.RememberedFact;
import com.flowcortex.chat.config.ChatMemoryProperties;
import com.flowcortex.chat.config.ChatMemorySwitch;
import com.flowcortex.chat.memory.MemoryFactStore;
import com.flowcortex.chat.memory.MemoryFactStore.Fact;
import com.flowcortex.onboarding.api.OnboardingProfile;
import com.flowcortex.onboarding.api.OnboardingProfiles;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component("chatMemberMemory")
class MemberMemoryImpl implements MemberMemory {

    private static final Logger LOG = LoggerFactory.getLogger(MemberMemoryImpl.class);

    private final OnboardingProfiles onboarding;
    private final MemoryFactStore factStore;
    private final ChatMemorySwitch memorySwitch;
    private final ChatMemoryProperties memoryProperties;

    MemberMemoryImpl(OnboardingProfiles onboarding, MemoryFactStore factStore, ChatMemorySwitch memorySwitch,
            ChatMemoryProperties memoryProperties) {
        this.onboarding = onboarding;
        this.factStore = factStore;
        this.memorySwitch = memorySwitch;
        this.memoryProperties = memoryProperties;
    }

    @Override
    public String promptBlock(UUID ownerId) {
        Read<Optional<OnboardingProfile>> profile = read("onboarding", () -> onboarding.find(ownerId));
        List<Fact> remembered = readFacts(ownerId);
        return MemberBlock.render(profile.readable() ? profile.value().orElse(null) : null, null, remembered);
    }

    @Override
    public List<RememberedFact> facts(UUID ownerId) {
        return readFacts(ownerId).stream()
                .map(f -> new RememberedFact(f.id(), f.key(), f.label(), f.value(), f.updatedAt()))
                .toList();
    }

    private List<Fact> readFacts(UUID ownerId) {
        if (!memorySwitch.enabled()) {
            return List.of();
        }
        Read<List<Fact>> found = read("memory", () -> factStore.optedOut(ownerId) ? List.of()
                : factStore.newest(ownerId, memoryProperties.factsPerTurn()));
        return found.readable() ? found.value() : List.of();
    }

    private static <T> Read<T> read(String part, Supplier<T> source) {
        try {
            return Read.of(source.get());
        } catch (RuntimeException e) {
            LOG.warn("chat.member_memory part={} outcome=read_failed error={}", part, e.getClass().getSimpleName());
            return Read.unreadable();
        }
    }
}
