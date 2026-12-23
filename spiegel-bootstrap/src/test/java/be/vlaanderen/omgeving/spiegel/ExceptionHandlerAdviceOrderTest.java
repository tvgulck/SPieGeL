package be.vlaanderen.omgeving.spiegel;

import static org.assertj.core.api.Assertions.assertThat;

import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ContentNegotiationProblemHandler;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ProblemDetailAdvice;
import be.vlaanderen.omgeving.spiegel.adapter.in.rest.model.exception.ResourceNotFoundHandler;
import be.vlaanderen.omgeving.spiegel.model.exception.ResourceNotFoundException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.core.annotation.Order;
import org.springframework.web.method.ControllerAdviceBean;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.handler.HandlerExceptionResolverComposite;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

/**
 * Full-boot wiring pin for the deterministic exception-advice order (follow-up of the
 * unknown-document investigation: {@code GET /doc/organisatie/999} answered 500 instead of 404 in
 * the full boot). Spring resolves an exception across {@code @ControllerAdvice} beans in advice
 * order — the first advice whose handler mapping matches wins, and exception specificity is only
 * compared within one advice — so the unordered catch-all of {@link ProblemDetailAdvice} shadows
 * {@link ResourceNotFoundHandler} whenever the catch-all advice is discovered first, which is the
 * component-scan order of the full boot. Every curated slice imports the advices in a hand-picked
 * order and therefore cannot see this; this test boots the real {@link SpiegelApplication} context
 * and inspects the actual {@link ExceptionHandlerExceptionResolver} of the {@link
 * HandlerExceptionResolverComposite} the {@code DispatcherServlet} serves requests with — the very
 * structure whose advice cache the resolver iterates at request time. The scheme under pin: {@link
 * ContentNegotiationProblemHandler} first (highest precedence), the specific {@link
 * ResourceNotFoundHandler} after it, the {@link ProblemDetailAdvice} catch-all last (lowest
 * precedence) — explicit {@code @Order} values, never scan or import order.
 */
@SpringBootTest
class ExceptionHandlerAdviceOrderTest {

  @Autowired private ApplicationContext context;

  /**
   * The {@link ExceptionHandlerExceptionResolver} of the real boot: the one inside the {@link
   * HandlerExceptionResolverComposite} bean the {@code DispatcherServlet} resolves exceptions with,
   * not a freshly constructed instance.
   */
  private ExceptionHandlerExceptionResolver exceptionHandlerExceptionResolver() {
    String[] composites = context.getBeanNamesForType(HandlerExceptionResolverComposite.class);
    assertThat(composites).as("handler exception resolver composites of the real boot").hasSize(1);
    HandlerExceptionResolverComposite composite =
        context.getBean(composites[0], HandlerExceptionResolverComposite.class);
    for (HandlerExceptionResolver resolver : composite.getExceptionResolvers()) {
      if (resolver instanceof ExceptionHandlerExceptionResolver exceptionResolver) {
        return exceptionResolver;
      }
    }
    throw new AssertionError("no ExceptionHandlerExceptionResolver in the real boot's composite");
  }

  private Map<ControllerAdviceBean, ExceptionHandlerMethodResolver> adviceCache() {
    return exceptionHandlerExceptionResolver().getExceptionHandlerAdviceCache();
  }

  /** The advice types of the real boot, in the resolver's cache iteration order. */
  private List<Class<?>> adviceOrder() {
    List<Class<?>> order = new ArrayList<>();
    for (ControllerAdviceBean advice : adviceCache().keySet()) {
      order.add(advice.getBeanType());
    }
    return order;
  }

  private static ControllerAdviceBean adviceBeanOf(
      Map<ControllerAdviceBean, ExceptionHandlerMethodResolver> cache, Class<?> type) {
    for (ControllerAdviceBean advice : cache.keySet()) {
      if (advice.getBeanType().equals(type)) {
        return advice;
      }
    }
    throw new AssertionError("no advice bean of type " + type.getName() + " in " + cache.keySet());
  }

  @Test
  void theRealBootRegistersAllThreeExceptionAdvices() {
    assertThat(adviceOrder())
        .as("advice cache of the real boot")
        .contains(
            ContentNegotiationProblemHandler.class,
            ResourceNotFoundHandler.class,
            ProblemDetailAdvice.class);
  }

  @Test
  void resourceNotFoundHandlerPrecedesTheCatchAllInTheRealAdviceOrder() {
    // The routing precondition, pinned where no curated slice can pin it: in the resolver's actual
    // advice cache of the full boot, the specific 404 handler comes before the catch-all, and the
    // content-negotiation advice before both.
    List<Class<?>> order = adviceOrder();
    int contentNegotiation = order.indexOf(ContentNegotiationProblemHandler.class);
    int resourceNotFound = order.indexOf(ResourceNotFoundHandler.class);
    int catchAll = order.indexOf(ProblemDetailAdvice.class);
    assertThat(resourceNotFound)
        .as("index of ResourceNotFoundHandler in the real advice order %s", order)
        .isGreaterThanOrEqualTo(0);
    assertThat(catchAll)
        .as("index of ProblemDetailAdvice in the real advice order %s", order)
        .isGreaterThanOrEqualTo(0);
    assertThat(contentNegotiation)
        .as("index of ContentNegotiationProblemHandler in the real advice order %s", order)
        .isLessThan(resourceNotFound);
    assertThat(resourceNotFound)
        .as(
            "ResourceNotFoundHandler must be consulted before the ProblemDetailAdvice catch-all in"
                + " the real advice order %s",
            order)
        .isLessThan(catchAll);
  }

  @Test
  void theFirstAdviceThatHandlesResourceNotFoundIsThe404Handler() {
    // The resolution itself, replayed against the real cache in its actual iteration order: the
    // first advice whose handler mapping matches a ResourceNotFoundException must be the 404
    // handler, not the catch-all (which would answer 500).
    for (Map.Entry<ControllerAdviceBean, ExceptionHandlerMethodResolver> entry :
        adviceCache().entrySet()) {
      if (entry.getValue().resolveMethodByExceptionType(ResourceNotFoundException.class) != null) {
        assertThat(entry.getKey().getBeanType())
            .as(
                "first advice in the real cache order %s that handles ResourceNotFoundException",
                adviceOrder())
            .isEqualTo(ResourceNotFoundHandler.class);
        return;
      }
    }
    throw new AssertionError("no advice in the real boot handles ResourceNotFoundException");
  }

  @Test
  void theAdviceOrderIsExplicitAndDeterministic() {
    // The scheme, pinned by value so it cannot silently fall back to scan or import order:
    // ContentNegotiationProblemHandler highest, ResourceNotFoundHandler explicitly after it,
    // ProblemDetailAdvice explicitly lowest. Both reordered advices carry their own @Order.
    Map<ControllerAdviceBean, ExceptionHandlerMethodResolver> cache = adviceCache();
    ControllerAdviceBean contentNegotiation =
        adviceBeanOf(cache, ContentNegotiationProblemHandler.class);
    ControllerAdviceBean resourceNotFound = adviceBeanOf(cache, ResourceNotFoundHandler.class);
    ControllerAdviceBean catchAll = adviceBeanOf(cache, ProblemDetailAdvice.class);
    assertThat(AnnotationUtils.findAnnotation(ResourceNotFoundHandler.class, Order.class))
        .as("ResourceNotFoundHandler must declare an explicit @Order")
        .isNotNull();
    assertThat(AnnotationUtils.findAnnotation(ProblemDetailAdvice.class, Order.class))
        .as("ProblemDetailAdvice must declare an explicit @Order")
        .isNotNull();
    assertThat(contentNegotiation.getOrder())
        .as("ContentNegotiationProblemHandler runs first")
        .isLessThan(resourceNotFound.getOrder());
    assertThat(resourceNotFound.getOrder())
        .as(
            "ResourceNotFoundHandler (order %s) must be ordered before the ProblemDetailAdvice"
                + " catch-all (order %s)",
            resourceNotFound.getOrder(), catchAll.getOrder())
        .isLessThan(catchAll.getOrder());
    assertThat(catchAll.getOrder())
        .as("ProblemDetailAdvice catch-all runs last")
        .isEqualTo(Ordered.LOWEST_PRECEDENCE);
  }
}
