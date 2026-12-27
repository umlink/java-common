package com.example.platform.chat.service.model;

import com.example.platform.chat.config.ChatCatalog;
import com.example.platform.chat.config.ChatCatalog.Target;
import com.example.platform.chat.config.ChatSettings;
import com.example.platform.chat.domain.ChatError;
import com.example.platform.chat.domain.ChatFailure;
import com.example.platform.chat.domain.ChatFileType.Formats;
import com.example.platform.chat.domain.ChatIdentity;
import com.example.platform.chat.domain.ChatInputs;
import com.example.platform.chat.domain.ChatInputs.Model;
import com.example.platform.chat.domain.ChatInputs.Options;
import com.example.platform.chat.domain.ChatInputs.Selection;
import com.example.platform.chat.domain.ChatOutputType;
import com.example.platform.chat.mapper.ChatInputMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(ChatSettings.PROFILE)
public class ChatModels {
    private static final String DEFAULT_MODEL = "default";
    private final ChatInputMapper mapper;
    private final ChatCatalog catalog;
    private final Target fallback;
    private final ChatSettings settings;

    public ChatModels(ChatInputMapper mapper, ChatCatalog catalog, ChatSettings settings) {
        this.mapper = mapper;
        this.catalog = catalog;
        this.settings = settings;
        fallback = new Target(settings.modelUrl(), settings.apiKey(), settings.model(), catalog.defaultProvider(),
                List.of(), settings.modelImageBudget() > 0, settings.modelTextFiles(), settings.modelDeepseekFiles(), false,
                settings.modelImageBudget(), null, null, ChatOutputType.TEXT);
        fallback.limits(settings);
        catalog.targets().values().forEach(target -> target.limits(settings));
    }

    public record Choice(String modelId, String displayName, String provider, String modelVersion,
                         boolean supportsMultimodal, boolean textFiles, List<String> reasoningEfforts,
                         String outputType, PromptBudget.InputBudget inputBudget, Formats fileTypes) {}

    public List<Choice> list(boolean includeImage) {
        List<Choice> result = new ArrayList<>();
        result.add(choice(legacy(), fallback));
        for (Model model : mapper.models()) {
            Target target = catalog.targets().get(model.id());
            if (available(model, target) && (includeImage || model.outputType() == ChatOutputType.TEXT)) {
                result.add(choice(model, target));
            }
        }
        return result;
    }

    private boolean available(Model model, Target target) {
        return model != null && model.enabled() && target != null && model.outputType() == target.outputType()
                && (model.outputType() == ChatOutputType.TEXT || catalog.storage() != null);
    }

    public List<Model> registrations() { return mapper.models(); }

    public void register(String id, String name, boolean images, boolean textFiles, List<String> efforts, boolean enabled,
                         ChatOutputType outputType) {
        ChatInputs.validateModelId(id);
        if (name == null || name.isBlank() || name.length() > 80 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        Target target = catalog.targets().get(id);
        if (target == null || target.outputType() != outputType
                || images && !target.images() || textFiles && !target.textFiles()) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        if (efforts == null || efforts.stream().anyMatch(e -> e == null || !target.efforts().contains(e))) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        Model old = mapper.model(id);
        if (old != null && old.outputType() != outputType) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        mapper.saveModel(new Model(id, name.strip(), images, textFiles,
                String.join(",", efforts.stream().distinct().toList()), enabled, outputType));
    }

    private Model legacy() {
        return new Model(DEFAULT_MODEL, fallback.model().substring(0, Math.min(80, fallback.model().length())),
                fallback.images(), fallback.textFiles(), "", true, ChatOutputType.TEXT);
    }

    private Choice choice(Model model, Target target) {
        boolean storage = catalog.storage() != null;
        boolean images = storage && model.images() && target.images();
        boolean files = storage && model.textFiles() && target.textFiles();
        boolean documents = files && target.deepseekFiles();
        List<String> efforts = java.util.Arrays.stream(model.efforts().split(",")).filter(target.efforts()::contains).toList();
        String version = ChatIdentity.digest(model.id(), target.url(), target.model(), target.provider(),
                String.join(",", efforts), Boolean.toString(images), Boolean.toString(files),
                Boolean.toString(target.completionTokens()), Integer.toString(target.imageBudget()));
        var limits = target.limits(settings);
        if (model.outputType() == ChatOutputType.IMAGE) {
            version = ChatIdentity.digest("image-v1", version, "n=1");
        } else if (limits.maxOutputTokens() != null || limits.contextTokens() != target.defaultContextTokens()) {
            // Preserve existing model versions for automatic settings, including resumable replies.
            version = ChatIdentity.digest("limits-v1", version, Integer.toString(limits.contextTokens()),
                    Objects.toString(limits.maxOutputTokens(), "auto"));
        }
        if (documents) version = ChatIdentity.digest("deepseek-files-v1", version);
        var budget = !images && !files ? null
                : PromptBudget.inputBudget(settings.systemPrompt(), limits, images ? target.imageBudget() : 0);
        return new Choice(model.id(), model.displayName(), target.provider(), version, images, files, efforts,
                model.outputType().code(), budget, Formats.enabled(images, files, documents));
    }

    public record Resolved(Selection selection, Target target, Choice choice) {
        public PromptBudget.InputBudget inputBudget(ChatSettings settings) {
            return choice.inputBudget() != null ? choice.inputBudget()
                    : PromptBudget.inputBudget(settings.systemPrompt(), target.limits(settings), 0);
        }
    }

    public Resolved currentText(String id) {
        var selected = current(id, null);
        if (selected.selection().outputType() != ChatOutputType.TEXT) throw new ChatFailure(ChatError.INVALID_INPUT);
        return selected;
    }

    private Resolved current(String id, String effort) {
        boolean legacy = id == null || DEFAULT_MODEL.equals(id);
        Target target = legacy ? fallback : catalog.targets().get(id);
        Model row = legacy ? legacy() : mapper.model(id);
        if (!available(row, target)) throw new ChatFailure(ChatError.MODEL_CHANGED);
        Choice choice = choice(row, target);
        if (effort != null && !choice.reasoningEfforts().contains(effort)) {
            throw new ChatFailure(ChatError.MODEL_CHANGED);
        }
        return new Resolved(new Selection(choice.modelId(), row.displayName(), target.provider(),
                choice.modelVersion(), effort, row.outputType()), target, choice);
    }

    public Resolved resolve(String id, String version, String effort) {
        var selected = current(id, effort);
        // Only legacy requests for the built-in model may omit the version.
        if (version == null && DEFAULT_MODEL.equals(selected.selection().modelId())) return selected;
        if (!selected.selection().modelVersion().equals(version)) throw new ChatFailure(ChatError.MODEL_CHANGED);
        return selected;
    }

    public void recheck(Selection selection) {
        // Only registered models can change while a request is being prepared.
        if (!DEFAULT_MODEL.equals(selection.modelId())) {
            resolve(selection.modelId(), selection.modelVersion(), selection.effort());
        }
    }

    public Resolved forRun(String run) {
        Selection s = mapper.selection(run);
        if (s == null) throw new ChatFailure(ChatError.MODEL_CHANGED);
        Resolved selected = resolve(s.modelId(), s.modelVersion(), s.effort());
        if (!selected.target().provider().equals(s.provider())) throw new ChatFailure(ChatError.PROVIDER_BLOCKED);
        return selected;
    }

    public Resolved select(String session, Options options, String retry) {
        Selection old = retry == null ? null : mapper.selection(retry);
        Resolved result = options.modelId() == null && old != null
                ? resolve(old.modelId(), old.modelVersion(), old.effort())
                : resolve(options.modelId(), options.modelVersion(), options.reasoningEffort());
        // A continuation can pin the confirmed destination, never replace the original model.
        if (options.continuation() && options.modelVersion() != null
                && !options.modelVersion().equals(result.selection().modelVersion())) {
            throw new ChatFailure(ChatError.MODEL_CHANGED);
        }
        if (result.selection().outputType() != options.outputType()
                || retry != null && (old == null ? ChatOutputType.TEXT : old.outputType()) != options.outputType()) {
            throw new ChatFailure(ChatError.INVALID_INPUT);
        }
        String recipient = result.target().provider();
        // Pre-V4 runs can lack a model or recipient. The current default cannot establish their origin.
        boolean changed = retry != null && (old == null || !recipient.equals(old.provider()));
        if (changed || mapper.otherProvider(session, recipient)) {
            checkProviderChange(options.allowProviderChange());
        }
        return result;
    }

    public void checkProviderChange(boolean confirmed) {
        if (!catalog.allowProviderSwitch() || !confirmed) {
            throw new ChatFailure(catalog.allowProviderSwitch() ? ChatError.CONFIRM_PROVIDER : ChatError.PROVIDER_BLOCKED);
        }
    }
}
