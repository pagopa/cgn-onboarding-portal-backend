package it.gov.pagopa.cgn.portal.facade;

import it.gov.pagopa.cgn.portal.IntegrationAbstractTest;
import it.gov.pagopa.cgn.portal.TestUtils;
import it.gov.pagopa.cgn.portal.email.TemplateEmail;
import it.gov.pagopa.cgn.portal.service.ExportService;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
class EmailTemplateTest
        extends IntegrationAbstractTest {

    @Autowired
    protected TemplateEngine htmlTemplateEngine;

    @Test
    void templateFileIsOnClasspath() {
        verifyIsOnPath(TemplateEmail.CLEAN_DISCOUNT_BUCKET_CODES);
        verifyIsOnPath(TemplateEmail.SEND_DISCOUNTS_TO_EYCA);
        verifyIsOnPath(TemplateEmail.SEND_DISCOUNTS_TO_EYCA_FAILURE);
        verifyIsOnPath(TemplateEmail.SEND_EYCA_MANUAL_CHANGES_TO_DEPT);
    }

    @Test
    void bodyShouldContainExpectedValuesForCleanDiscountBucketCodes() {
        long deletedCodes = 1234L;
        String retentionPeriod = "P180D";
        Instant cutoff = Instant.parse("2025-01-01T00:00:00Z");
        Duration execTime = Duration.ofSeconds(12);

        Context ctx = new Context();
        ctx.setVariable("deletedCodes", deletedCodes);
        ctx.setVariable("retentionPeriod", retentionPeriod);
        ctx.setVariable("cutoff", cutoff);
        ctx.setVariable("execTime", execTime);

        String body = htmlTemplateEngine.process(TemplateEmail.CLEAN_DISCOUNT_BUCKET_CODES.getTemplateName(), ctx);

        assertNotNull(body);
        assertTrue(body.contains("Clean Discount Bucket Codes job è terminato con successo."));

        assertTrue(body.contains(String.valueOf(deletedCodes)),
                   "Body should contain deletedCodes");
        assertTrue(body.contains(retentionPeriod),
                   "Body should contain retentionPeriod");
        assertTrue(body.contains(cutoff.toString()),
                   "Body should contain cutoff Instant");
        assertTrue(body.contains(execTime.toString()),
                   "Body should contain execTime Duration");
    }

    @Test
    void bodyShouldContainExpectedValuesForSendDiscountsToEyca() {
        int entitiesToCreateOnEyca = 12;
        int entitiesToUpdateOnEyca = 34;
        int entitiesToDeleteOnEyca = 10;

        Context ctx = new Context();
        ctx.setVariable("entitiesToCreateOnEyca", entitiesToCreateOnEyca);
        ctx.setVariable("entitiesToUpdateOnEyca", entitiesToUpdateOnEyca);
        ctx.setVariable("entitiesToDeleteOnEyca", entitiesToDeleteOnEyca);

        String body = htmlTemplateEngine.process(TemplateEmail.SEND_DISCOUNTS_TO_EYCA.getTemplateName(), ctx);

        assertNotNull(body);
        assertTrue(body.contains("Send Discounts To Eyca Job è terminato con successo."));

        assertTrue(body.contains(String.valueOf(entitiesToCreateOnEyca)),
                   "Body should contain entitiesToCreateOnEyca");
        assertTrue(body.contains(String.valueOf(entitiesToUpdateOnEyca)),
                   "Body should contain entitiesToUpdateOnEyca");
        assertTrue(body.contains(String.valueOf(entitiesToDeleteOnEyca)),
                   "Body should contain entitiesToDeleteOnEyca");
        assertFalse(body.contains("Opportunità rifiutate da EYCA"), "Body should not contain the rejections table");
        assertFalse(body.contains("Immagini non inviate a EYCA"), "Body should not contain the images table");
    }

    @Test
    void bodyShouldContainImagesNotSentForSendDiscountsToEyca() {
        Context ctx = new Context();
        ctx.setVariable("entitiesToCreateOnEyca", 0);
        ctx.setVariable("entitiesToUpdateOnEyca", 1);
        ctx.setVariable("entitiesToDeleteOnEyca", 0);
        ctx.setVariable("imagesNotSentToEyca",
                        List.of(new ExportService.EycaSkippedImageRowView(42L,
                                                                          "Vendor <test>",
                                                                          "Immagine di 2,0 MB, oltre il limite di 1 MB")));

        String body = htmlTemplateEngine.process(TemplateEmail.SEND_DISCOUNTS_TO_EYCA.getTemplateName(), ctx);

        assertTrue(body.contains("Immagini non inviate a EYCA"));
        assertTrue(body.contains("42"));
        assertTrue(body.contains("Vendor &lt;test&gt;"));
        assertTrue(body.contains("Immagine di 2,0 MB, oltre il limite di 1 MB"));
    }

    @Test
    void bodyShouldNotContainImagesTableWhenNoImageIsSkipped() {
        Context ctx = new Context();
        ctx.setVariable("entitiesToCreateOnEyca", 0);
        ctx.setVariable("entitiesToUpdateOnEyca", 1);
        ctx.setVariable("entitiesToDeleteOnEyca", 0);
        ctx.setVariable("imagesNotSentToEyca", List.of());

        String body = htmlTemplateEngine.process(TemplateEmail.SEND_DISCOUNTS_TO_EYCA.getTemplateName(), ctx);

        assertFalse(body.contains("Immagini non inviate a EYCA"));
    }

    @Test
    void bodyShouldContainRejectionsForSendDiscountsToEyca() {
        Context ctx = new Context();
        ctx.setVariable("entitiesToCreateOnEyca", 1);
        ctx.setVariable("entitiesToUpdateOnEyca", 0);
        ctx.setVariable("entitiesToDeleteOnEyca", 0);
        ctx.setVariable("rejectedOnEyca",
                        List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_CREATE,
                                                                       42L,
                                                                       "Vendor <test>",
                                                                       103,
                                                                       "brand_description: missing.")));

        String body = htmlTemplateEngine.process(TemplateEmail.SEND_DISCOUNTS_TO_EYCA.getTemplateName(), ctx);

        assertTrue(body.contains("Opportunità rifiutate da EYCA"));
        assertTrue(body.contains(ExportService.OPERATION_CREATE));
        assertTrue(body.contains("42"));
        assertTrue(body.contains("Vendor &lt;test&gt;"));
        assertTrue(body.contains("103"));
        assertTrue(body.contains("brand_description: missing."));
    }

    @Test
    void bodyShouldContainExpectedValuesForSendDiscountsToEycaFailure() {
        Context ctx = new Context();
        ctx.setVariable("errorDescription", "429 Too Many Requests <test>");

        String body = htmlTemplateEngine.process(TemplateEmail.SEND_DISCOUNTS_TO_EYCA_FAILURE.getTemplateName(), ctx);

        assertNotNull(body);
        assertTrue(body.contains("Send Discounts To Eyca Job non è stato completato."));
        assertTrue(body.contains("429 Too Many Requests &lt;test&gt;"));
    }


    @Test
    void bodyShouldContainExpectedValuesForSendEycaManualChangesToDept() {
        List<ExportService.EycaManualRowView> rows = null;
        Context ctx = null;
        String body = null;

        rows = TestUtils.getEycaManualRowViews("_created");
        ctx = new Context();
        ctx.setVariable("createdOnEyca", rows);
        body = htmlTemplateEngine.process(TemplateEmail.SEND_EYCA_MANUAL_CHANGES_TO_DEPT.getTemplateName(), ctx);

        assertTrue(body.contains(String.valueOf("ccdbId1_created")),
                   "Body should contain ccdbId1_created");
        assertFalse(body.contains(String.valueOf("ccdbId1_update")),
                    "Body should not contain ccdbId1_update");
        assertFalse(body.contains(String.valueOf("ccdbId1_delete")),
                    "Body should not contain ccdbId1_delete");

        rows = TestUtils.getEycaManualRowViews("_update");
        ctx = new Context();
        ctx.setVariable("toUpdateOnEyca", rows);
        body = htmlTemplateEngine.process(TemplateEmail.SEND_EYCA_MANUAL_CHANGES_TO_DEPT.getTemplateName(), ctx);

        assertFalse(body.contains(String.valueOf("ccdbId1_created")),
                    "Body should contain ccdbId1_created");
        assertTrue(body.contains(String.valueOf("ccdbId1_update")),
                   "Body should contain ccdbId1_update");
        assertFalse(body.contains(String.valueOf("ccdbId1_delete")),
                    "Body should not contain ccdbId1_delete");

        rows = TestUtils.getEycaManualRowViews("_delete");
        ctx = new Context();
        ctx.setVariable("toDeleteOnEyca", rows);
        body = htmlTemplateEngine.process(TemplateEmail.SEND_EYCA_MANUAL_CHANGES_TO_DEPT.getTemplateName(), ctx);

        assertFalse(body.contains(String.valueOf("ccdbId1_created")),
                    "Body should not contain ccdbId1_created");
        assertFalse(body.contains(String.valueOf("ccdbId1_update")),
                    "Body should contain ccdbId1_update");
        assertTrue(body.contains(String.valueOf("ccdbId1_delete")),
                   "Body should contain ccdbId1_delete");

        ctx = new Context();
        ctx.setVariable("createdOnEyca", TestUtils.getEycaManualRowViews("_created"));
        ctx.setVariable("toUpdateOnEyca", TestUtils.getEycaManualRowViews("_update"));
        ctx.setVariable("toDeleteOnEyca", TestUtils.getEycaManualRowViews("_delete"));
        body = htmlTemplateEngine.process(TemplateEmail.SEND_EYCA_MANUAL_CHANGES_TO_DEPT.getTemplateName(), ctx);

        assertTrue(body.contains(String.valueOf("ccdbId1_created")),
                   "Body should contain ccdbId1_created");
        assertTrue(body.contains(String.valueOf("ccdbId1_update")),
                   "Body should contain ccdbId1_update");
        assertTrue(body.contains(String.valueOf("ccdbId1_delete")),
                   "Body should contain ccdbId1_delete");

        assertNotNull(body);
        assertTrue(body.contains("Ricevi questo messaggio perché sei iscritto al gruppo CGN Email Diagnostic."));

    }

    @Test
    void templateEmailEnumShouldExposeTemplateName() {
        assertEquals(
                "email/send-eyca-manual-changes-to-dept.html",
                TemplateEmail.SEND_EYCA_MANUAL_CHANGES_TO_DEPT.getTemplateName()
        );
    }


    private void verifyIsOnPath(@NotNull TemplateEmail te) {
        var is = getClass().getClassLoader().getResourceAsStream("templates/"+te.getTemplateName());
        assertNotNull(is, String.format ("%s Template HTML non trovato sul classpath",te));
    }

}