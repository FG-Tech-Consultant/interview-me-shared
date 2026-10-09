package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.lc4j.rerank.CompressingContentAggregator;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.injector.ContentInjector;

import java.util.List;

/**
 * Spec 053 L-026 (C12) — LangChain4j's {@code DefaultContentInjector} appends the retrieved
 * contents to the USER message. Behind the claude-proxy the prompt position is load-bearing (the
 * context belongs in the SYSTEM prompt, the user turn must stay the visitor's words), so this
 * injector leaves the user message UNCHANGED and hands the rendered context to the pipeline
 * ({@link RagRun#context()}), which returns it to the prompt assembler for the system prompt.
 *
 * <p>Rendering is {@link RagContextRenderer}'s ({@code --- TYPE ---} blocks, optional
 * {@code --- Graph Context ---}, sentinel). A compressed context passes through verbatim.
 */
public final class SystemPromptContentInjector implements ContentInjector {

    private final RagContextRenderer renderer;
    private final boolean withGraph;

    public SystemPromptContentInjector(RagContextRenderer renderer, boolean withGraph) {
        this.renderer = renderer;
        this.withGraph = withGraph;
    }

    @Override
    public ChatMessage inject(List<Content> contents, ChatMessage chatMessage) {
        String context = contents.size() == 1 && CompressingContentAggregator.isCompressed(contents.get(0))
                ? contents.get(0).textSegment().text()
                : renderer.render(contents, withGraph);
        RagRun run = RagRun.current();
        if (run != null) {
            run.context(context);
        }
        return chatMessage;
    }
}
