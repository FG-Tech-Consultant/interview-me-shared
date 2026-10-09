package com.interviewme.config;

import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spec 038 Phase 1 — startup validator that walks every {@code @RestController}
 * bean and emits a WARN for each {@code @RequestMapping}-annotated method that
 * (a) has no {@link LlmResilience} marker AND (b) sits in a service tree that
 * transitively depends on {@code LlmRouterService} or
 * {@code ByokAwareLlmRouter}.
 *
 * <h2>Heuristic</h2>
 * <p>We inspect the <strong>bean dependency graph</strong> via
 * {@link ConfigurableListableBeanFactory#getDependenciesForBean(String)}, not
 * the call graph (call-graph analysis is fragile under Spring proxies / CGLIB
 * subclasses). False positives are mitigated by the developer simply adding
 * the annotation with a {@code rationale} explaining the workaround
 * (per Plan §3.1 + §11 R2).</p>
 *
 * <p>Depth limit: {@code DEFAULT_MAX_DEPTH=4}. The dependency graph in this
 * codebase is shallow — Controller → Service → Router is depth 2; chains
 * involving facade/decorator like {@code ByokAwareLlmRouter} bottom out at
 * depth 3. Depth 4 leaves comfortable headroom. Documented limit:
 * controllers wired more than 4 hops from the LLM router (none today) will
 * NOT be flagged. If that becomes a real concern, raise
 * {@code app.llm-resilience.validator.max-depth}.</p>
 *
 * <h2>Phase 1 mode</h2>
 * <p>Defaults to <strong>WARN-only</strong>. The
 * {@code app.llm-resilience.validator.fail-on-unmarked} property (default
 * {@code false}) controls whether boot fails listing every offender. Phase 2
 * will flip this to {@code true} once all 11 existing endpoints carry the
 * marker.</p>
 *
 * <h2>Boot symmetry with 037</h2>
 * <p>Spec 037 fails boot when {@code prod} profile coexists with
 * {@code app.test.llm-fake.enabled=true}. Once Phase 2 flips
 * {@code fail-on-unmarked=true}, an unmarked AI controller is also a
 * misconfiguration that fails boot — same ergonomics.</p>
 */
@Component
@ConfigurationProperties(prefix = "app.llm-resilience.validator")
@Slf4j
public class LlmResilienceContractValidator implements ApplicationListener<ContextRefreshedEvent> {

    /**
     * Service-layer types whose presence in a controller's transitive
     * dependency graph triggers the contract requirement. Compared by simple
     * class name to avoid hard imports across module boundaries
     * ({@code ByokAwareLlmRouter} lives in {@code backend/}, not in
     * {@code ai-chat/} or {@code sboot/}).
     */
    static final Set<String> LLM_TYPES = Set.of(
            "LlmRouterService",
            "ByokAwareLlmRouter",
            // Spec 053 C-009 — the profile-chat engine seam. ChatService reaches the LLM
            // only through it, and on the framework branches the engine may hold a
            // framework model instead of a router reference.
            "ProfileChatEngine"
    );

    /** Defaults documented in javadoc; overridable via application.yml. */
    private boolean failOnUnmarked = false;
    private int maxDepth = 4;

    public void setFailOnUnmarked(boolean failOnUnmarked) {
        this.failOnUnmarked = failOnUnmarked;
    }

    public void setMaxDepth(int maxDepth) {
        if (maxDepth > 0) {
            this.maxDepth = maxDepth;
        }
    }

    public boolean isFailOnUnmarked() {
        return failOnUnmarked;
    }

    public int getMaxDepth() {
        return maxDepth;
    }

    @Override
    public void onApplicationEvent(ContextRefreshedEvent event) {
        ApplicationContext ctx = event.getApplicationContext();
        // Only run for the root context; ignore child / management contexts
        // to avoid double-scanning during refresh fan-out.
        if (ctx.getParent() != null) {
            return;
        }
        if (!(ctx instanceof ConfigurableApplicationContext cac)) {
            return;
        }
        ConfigurableListableBeanFactory beanFactory = cac.getBeanFactory();

        Map<String, Object> controllers = ctx.getBeansWithAnnotation(RestController.class);
        List<String> violations = new ArrayList<>();

        for (Map.Entry<String, Object> entry : controllers.entrySet()) {
            String beanName = entry.getKey();
            Class<?> targetType = AopProxyUnwrapper.userClass(entry.getValue());
            if (targetType == null) {
                continue;
            }

            // Walk the bean's dependency graph ONCE per controller and check
            // whether any LLM type appears within the configured depth.
            boolean reachesLlm = controllerReachesLlm(beanFactory, beanName);
            if (!reachesLlm) {
                continue;
            }

            for (Method method : targetType.getDeclaredMethods()) {
                if (!isMappedHandler(method)) {
                    continue;
                }
                LlmResilience marker = AnnotationUtils.findAnnotation(method, LlmResilience.class);
                if (marker == null) {
                    String violation = String.format(
                            "LLM_RESILIENCE_MISSING controller=%s method=%s",
                            targetType.getName(),
                            method.getName());
                    log.warn(violation);
                    violations.add(violation);
                } else {
                    // Sanity-check rationale only (per AGENTS.md the @Transactional
                    // boundary check is Phase 2 territory; Phase 1 stays minimal).
                    if (marker.value() == LlmResilienceMode.BUBBLE_503 && marker.retryAfterSeconds() <= 0) {
                        log.warn("LLM_RESILIENCE_INVALID controller={} method={} reason=retryAfterSeconds_must_be_positive",
                                targetType.getName(), method.getName());
                    }
                }
            }
        }

        if (violations.isEmpty()) {
            log.info("llm_resilience_validator OK controllers_scanned={} unmarked=0",
                    controllers.size());
            return;
        }

        log.warn("llm_resilience_validator unmarked_count={} fail_on_unmarked={}",
                violations.size(), failOnUnmarked);
        if (failOnUnmarked) {
            throw new IllegalStateException(
                    "LLM resilience contract violations (" + violations.size() + "). Annotate each "
                            + "controller method with @LlmResilience(value=...) per ADR-007. Offenders:\n  - "
                            + String.join("\n  - ", violations));
        }
    }

    /**
     * Walks the bean dependency graph rooted at {@code rootBeanName}, returning
     * {@code true} as soon as any dependency's target class has a simple name
     * matching one of {@link #LLM_TYPES}. Bounded by {@link #maxDepth} to keep
     * the scan cheap and to avoid cycles (visited set is the second guard).
     */
    boolean controllerReachesLlm(ConfigurableListableBeanFactory beanFactory, String rootBeanName) {
        Set<String> visited = new HashSet<>();
        return reaches(beanFactory, rootBeanName, 0, visited);
    }

    private boolean reaches(ConfigurableListableBeanFactory beanFactory,
                            String beanName,
                            int depth,
                            Set<String> visited) {
        if (depth > maxDepth || !visited.add(beanName)) {
            return false;
        }

        // Check this bean's own type.
        Class<?> type = safeGetType(beanFactory, beanName);
        if (type != null && isLlmType(type)) {
            return true;
        }

        String[] deps;
        try {
            deps = beanFactory.getDependenciesForBean(beanName);
        } catch (NoSuchBeanDefinitionException ex) {
            return false;
        }
        if (deps == null) {
            return false;
        }
        for (String dep : deps) {
            if (reaches(beanFactory, dep, depth + 1, visited)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Matches the bean's own simple name, or (Spec 053 C-009) the simple name of any
     * interface it implements — {@code ProfileChatEngine} is an interface whose bean
     * class differs per branch ({@code ManualProfileChatEngine}, ...).
     */
    static boolean isLlmType(Class<?> type) {
        if (LLM_TYPES.contains(type.getSimpleName())) {
            return true;
        }
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Class<?> iface : c.getInterfaces()) {
                if (LLM_TYPES.contains(iface.getSimpleName())) {
                    return true;
                }
            }
        }
        return false;
    }

    private Class<?> safeGetType(ConfigurableListableBeanFactory beanFactory, String beanName) {
        try {
            Class<?> t = beanFactory.getType(beanName);
            return t == null ? null : AopProxyUnwrapper.toUserClass(t);
        } catch (NoSuchBeanDefinitionException ex) {
            return null;
        }
    }

    private static boolean isMappedHandler(Method method) {
        return AnnotationUtils.findAnnotation(method, RequestMapping.class) != null;
    }

    /**
     * Tiny helper that strips Spring CGLIB / JDK proxy class names back to the
     * user-defined target class. Inlined to avoid pulling in
     * {@code AopProxyUtils} (which is in {@code spring-aop}) for callers that
     * may not have it on their classpath at validator-init time.
     */
    static final class AopProxyUnwrapper {
        private AopProxyUnwrapper() {}

        static Class<?> userClass(Object bean) {
            if (bean == null) {
                return null;
            }
            return toUserClass(bean.getClass());
        }

        static Class<?> toUserClass(Class<?> clazz) {
            if (clazz == null) {
                return null;
            }
            // Spring CGLIB proxy: e.g. com.foo.MyController$$EnhancerBySpringCGLIB$$abc123
            String name = clazz.getName();
            int idx = name.indexOf("$$");
            if (idx > 0 && clazz.getSuperclass() != null && clazz.getSuperclass() != Object.class) {
                return clazz.getSuperclass();
            }
            return clazz;
        }
    }
}
