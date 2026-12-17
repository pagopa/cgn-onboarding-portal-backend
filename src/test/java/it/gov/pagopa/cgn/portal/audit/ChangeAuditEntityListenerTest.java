package it.gov.pagopa.cgn.portal.audit;

import it.gov.pagopa.cgn.portal.config.SpringContextHolder;
import it.gov.pagopa.cgn.portal.enums.ChangeAuditOperationTypeEnum;
import it.gov.pagopa.cgn.portal.enums.ChangeAuditSubjectTypeEnum;
import it.gov.pagopa.cgn.portal.model.AgreementUserEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChangeAuditEntityListenerTest {

    private Object previousContext;

    @BeforeEach
    void saveSpringContext() {
        previousContext = ReflectionTestUtils.getField(SpringContextHolder.class, "context");
    }

    @AfterEach
    void restoreSpringContext() {
        ReflectionTestUtils.setField(SpringContextHolder.class, "context", previousContext);
    }

    @Test
    void Publish_ShouldIgnoreUnauditedEntitiesWithoutPublisherBeanLookup() {
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        ChangeAuditPayloadFactory payloadFactory = mock(ChangeAuditPayloadFactory.class);
        when(applicationContext.getBean(ChangeAuditPayloadFactory.class)).thenReturn(payloadFactory);
        when(payloadFactory.build(any(), eq(ChangeAuditOperationTypeEnum.INSERT)))
               .thenReturn(Optional.empty());
        new SpringContextHolder().setApplicationContext(applicationContext);

        ChangeAuditEntityListener listener = new ChangeAuditEntityListener();

        Assertions.assertDoesNotThrow(() -> listener.onPostPersist(new AgreementUserEntity()));
        verify(applicationContext, never()).publishEvent(any());
    }

    @Test
    void Publish_ShouldDispatchBuiltAuditEvent() {
        ApplicationContext applicationContext = mock(ApplicationContext.class);
        ChangeAuditPayloadFactory payloadFactory = mock(ChangeAuditPayloadFactory.class);
        when(applicationContext.getBean(ChangeAuditPayloadFactory.class)).thenReturn(payloadFactory);
        ChangeAuditEvent event = new ChangeAuditEvent(
                "agreement-id",
                "partner",
                "actor",
                ChangeAuditSubjectTypeEnum.AGREEMENT,
                ChangeAuditOperationTypeEnum.INSERT,
                Map.of("agreement_k", "agreement-id")
        );
        when(payloadFactory.build(any(), eq(ChangeAuditOperationTypeEnum.INSERT)))
               .thenReturn(Optional.of(event));
        new SpringContextHolder().setApplicationContext(applicationContext);

        ChangeAuditEntityListener listener = new ChangeAuditEntityListener();

        listener.onPostPersist(new AgreementUserEntity());

        verify(applicationContext).publishEvent(event);
    }
}