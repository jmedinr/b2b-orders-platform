package com.b2b.orders.infrastructure.config;

import com.b2b.orders.application.port.in.GetOrderUseCase;
import com.b2b.orders.application.port.in.ProcessOrderUseCase;
import com.b2b.orders.application.port.out.DecisionObserver;
import com.b2b.orders.application.port.out.IdGeneratorPort;
import com.b2b.orders.application.port.out.OrderEnrichmentPort;
import com.b2b.orders.application.port.out.OrderRepositoryPort;
import com.b2b.orders.application.port.out.ProcessingMetrics;
import com.b2b.orders.application.port.out.ResultPublisherPort;
import com.b2b.orders.application.service.GetOrderService;
import com.b2b.orders.application.service.ProcessOrderService;
import com.b2b.orders.domain.eligibility.EligibilityPolicy;
import com.b2b.orders.domain.idempotency.ReceivedEventClassifier;
import com.b2b.orders.domain.pricing.DiscountPolicy;
import com.b2b.orders.domain.pricing.LinePricer;
import com.b2b.orders.domain.pricing.OrderPricer;
import com.b2b.orders.domain.pricing.TaxPolicy;
import com.b2b.orders.domain.validation.OrderValidator;
import com.b2b.orders.infrastructure.http.CaffeineProductCache;
import com.b2b.orders.infrastructure.http.ExternalApiProperties;
import com.b2b.orders.infrastructure.http.HttpEnrichmentAdapter;
import com.b2b.orders.infrastructure.http.PassThroughProductCache;
import com.b2b.orders.infrastructure.http.ProductCache;
import com.b2b.orders.infrastructure.http.ProductCacheProperties;
import com.b2b.orders.infrastructure.kafka.KafkaConstants;
import com.b2b.orders.infrastructure.kafka.KafkaInfrastructure;
import com.b2b.orders.infrastructure.kafka.OrderCreatedListener;
import com.b2b.orders.infrastructure.kafka.OrderKafkaProperties;
import com.b2b.orders.infrastructure.observability.DecisionLogger;
import com.b2b.orders.infrastructure.observability.MicrometerProcessingMetrics;
import com.b2b.orders.infrastructure.observability.ProductCacheMetrics;
import com.b2b.orders.infrastructure.observability.PublicationPendingMetrics;
import com.b2b.orders.infrastructure.persistence.MongoClientFactory;
import com.b2b.orders.infrastructure.persistence.MongoOrderRepository;
import com.b2b.orders.infrastructure.persistence.MongoProperties;
import com.b2b.orders.infrastructure.persistence.OrderIndexes;
import com.b2b.orders.infrastructure.web.AccessLogFilter;
import com.b2b.orders.infrastructure.web.ProblemResponses;
import com.b2b.orders.infrastructure.web.SecurityHeadersFilter;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoCollection;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.UUID;
import org.bson.Document;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * The only place that knows every piece: it builds the domain and the use case, one adapter per port, and hands each
 * adapter its own validated properties. A property that does not validate stops the start-up (fail fast).
 */
@Configuration
@EnableKafka
@EnableConfigurationProperties({ExternalApiProperties.class, ProductCacheProperties.class, MongoProperties.class,
        OrderKafkaProperties.class})
public class OrderProcessorConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    SecurityHeadersFilter securityHeadersFilter() {
        return new SecurityHeadersFilter();
    }

    @Bean
    AccessLogFilter accessLogFilter(ProblemResponses problems) {
        return new AccessLogFilter(problems);
    }

    @Bean
    IdGeneratorPort idGenerator() {
        return () -> UUID.randomUUID().toString();
    }

    @Bean
    ProcessingMetrics processingMetrics(MeterRegistry registry) {
        return new MicrometerProcessingMetrics(registry);
    }

    @Bean
    ProductCacheMetrics productCacheMetrics(ProductCache cache) {
        return new ProductCacheMetrics(cache::hits, cache::misses);
    }

    @Bean
    DecisionObserver decisionObserver() {
        return new DecisionLogger();
    }

    @Bean
    ProcessOrderUseCase processOrderUseCase(OrderEnrichmentPort enrichment, OrderRepositoryPort repository,
            ResultPublisherPort publisher, IdGeneratorPort ids, DecisionObserver observer, ProcessingMetrics metrics,
            Clock clock) {
        return new ProcessOrderService(new OrderValidator(), new ReceivedEventClassifier(), new EligibilityPolicy(),
                new OrderPricer(new LinePricer(new TaxPolicy(), new DiscountPolicy())), enrichment, repository,
                publisher, ids, observer, metrics, clock);
    }

    @Bean
    ProductCache productCache(ProductCacheProperties properties) {
        return properties.enabled()
                ? new CaffeineProductCache(properties.ttl(), properties.maxSize(), System::nanoTime)
                : new PassThroughProductCache();
    }

    @Bean
    GetOrderUseCase getOrderUseCase(OrderRepositoryPort repository) {
        return new GetOrderService(repository);
    }

    @Bean(destroyMethod = "close")
    HttpEnrichmentAdapter orderEnrichment(ExternalApiProperties properties, ProductCache productCache) {
        return new HttpEnrichmentAdapter(properties, productCache);
    }

    @Bean(destroyMethod = "close")
    MongoClient mongoClient(MongoProperties properties) {
        return MongoClientFactory.create(properties);
    }

    @Bean
    MongoCollection<Document> ordersCollection(MongoClient client, MongoProperties properties,
            @Value("${order-processor.mongodb.ensure-indexes:true}") boolean ensureIndexes) {
        MongoCollection<Document> orders =
                client.getDatabase(properties.database()).getCollection(properties.collection());
        if (ensureIndexes) {
            OrderIndexes.ensure(orders);
        }
        return orders;
    }

    @Bean
    OrderRepositoryPort orderRepository(MongoCollection<Document> orders, Clock clock) {
        return new MongoOrderRepository(orders, clock);
    }

    @Bean
    PublicationPendingMetrics publicationPendingMetrics(OrderRepositoryPort repository, Clock clock) {
        return new PublicationPendingMetrics(repository, clock);
    }

    @Bean
    KafkaTemplate<String, byte[]> orderKafkaTemplate(OrderKafkaProperties properties) {
        return KafkaInfrastructure.template(properties);
    }

    @Bean
    ResultPublisherPort resultPublisher(KafkaTemplate<String, byte[]> template, OrderKafkaProperties properties) {
        return KafkaInfrastructure.resultPublisher(template, properties);
    }

    @Bean(name = KafkaConstants.CONTAINER_FACTORY)
    ConcurrentKafkaListenerContainerFactory<byte[], byte[]> orderCreatedContainerFactory(
            OrderKafkaProperties properties, KafkaTemplate<String, byte[]> template, IdGeneratorPort ids,
            ProcessingMetrics metrics, Clock clock) {
        return KafkaInfrastructure.containerFactory(properties, template, ids, metrics, clock);
    }

    @Bean
    OrderCreatedListener orderCreatedListener(ProcessOrderUseCase useCase, KafkaTemplate<String, byte[]> template,
            OrderKafkaProperties properties, IdGeneratorPort ids, ProcessingMetrics metrics, Clock clock) {
        return KafkaInfrastructure.listener(useCase, template, properties, ids, metrics, clock);
    }
}
