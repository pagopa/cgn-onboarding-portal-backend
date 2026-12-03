package it.gov.pagopa.cgn.portal.converter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.gov.pagopa.cgn.portal.TestUtils;
import it.gov.pagopa.cgn.portal.model.EycaDataExportViewEntity;
import it.gov.pagopa.cgnonboardingportal.eycadataexport.model.CategoryCodeEyca;
import it.gov.pagopa.cgnonboardingportal.eycadataexport.model.UpdateDiscountRequestEyca;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.Month;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpdateDataExportEycaWrapperConverterTest {

    private final UpdateDataExportEycaWrapperConverter converter = new UpdateDataExportEycaWrapperConverter();

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void toDto_serializedRequestOmitsFieldsWithoutValue() throws Exception {
        EycaDataExportViewEntity entity = TestUtils.getEycaDataExportForUpdate().getFirst();
        entity.setStartDate(LocalDate.of(2026, Month.JANUARY, 1));
        entity.setEndDate(LocalDate.of(2026, Month.DECEMBER, 31));

        UpdateDiscountRequestEyca request = converter.toDto(entity).getDataExportEyca();
        JsonNode body = objectMapper.readTree(objectMapper.writeValueAsString(request));

        assertEquals("1234", body.path("id").asText());
        assertEquals("name_local_0", body.path("name_local").asText());
        List.of("live", "local_id", "brand_description", "instructions", "terms_and_conditions",
                "instagram", "email", "phone")
            .forEach(field -> assertFalse(body.has(field), field));
        body.properties().forEach(field -> assertFalse(field.getValue().isNull(), field.getKey()));
        assertTrue(body.path("+tags").isArray());
        assertTrue(body.has("expiry_date"));
    }

    @Test
    void toDto_mapsEyca23ContentFieldsAndExpiryDate() {
        EycaDataExportViewEntity entity = TestUtils.getEycaDataExportForUpdate().getFirst();
        entity.setStartDate(LocalDate.of(2026, Month.JANUARY, 1));
        entity.setEndDate(LocalDate.of(2027, Month.APRIL, 30));
        entity.setTermsAndConditions("terms_en");
        entity.setTermsAndConditionsLocal("terms_it");
        entity.setInstructions("instructions_en");
        entity.setInstructionsLocal("instructions_it");
        entity.setBrandDescription("brand_en");
        entity.setBrandDescriptionLocal("brand_it");

        UpdateDiscountRequestEyca request = converter.toDto(entity).getDataExportEyca();

        assertEquals("terms_en", request.getTermsAndConditions());
        assertEquals("terms_it", request.getTermsAndConditionsLocal());
        assertEquals("instructions_en", request.getInstructions());
        assertEquals("instructions_it", request.getInstructionsLocal());
        assertEquals("brand_en", request.getBrandDescription());
        assertEquals("brand_it", request.getBrandDescriptionLocal());
        assertEquals(LocalDate.of(2027, Month.APRIL, 30), request.getExpiryDate());
    }

    @Test
    void toDto_categoriesUnknownOnEyca_addsAllWantedCategories() {
        UpdateDiscountRequestEyca request = toRequestWithCategories("HE,HB", null);

        assertEquals(List.of(CategoryCodeEyca.HB, CategoryCodeEyca.HE), request.getPlusCategories());
        assertTrue(request.getMinusCategories().isEmpty());
    }

    @Test
    void toDto_categoriesChangedOnEyca_addsMissingAndRemovesUnwantedCodes() {
        UpdateDiscountRequestEyca request = toRequestWithCategories("HB,HE", List.of("SP", "HB"));

        assertEquals(List.of(CategoryCodeEyca.HE), request.getPlusCategories());
        assertEquals(List.of(CategoryCodeEyca.SP), request.getMinusCategories());
    }

    @Test
    void toDto_categoriesAlreadyAlignedOnEyca_sendsNoChanges() {
        UpdateDiscountRequestEyca request = toRequestWithCategories("HB,HE", List.of("HE", "HB"));

        assertTrue(request.getPlusCategories().isEmpty());
        assertTrue(request.getMinusCategories().isEmpty());
    }

    @Test
    void toDto_unknownCategoryOnEyca_isNotRemoved() {
        UpdateDiscountRequestEyca request = toRequestWithCategories("HB", List.of("HB", "XX"));

        assertTrue(request.getPlusCategories().isEmpty());
        assertTrue(request.getMinusCategories().isEmpty());
    }

    @Test
    void toDto_withoutCategories_sendsNoCategoryChanges() {
        UpdateDiscountRequestEyca request = toRequestWithCategories("", List.of("HB"));

        assertTrue(request.getPlusCategories().isEmpty());
        assertTrue(request.getMinusCategories().isEmpty());
    }

    @Test
    void toDto_unknownWantedCategory_throwsIllegalArgumentException() {
        EycaDataExportViewEntity entity = TestUtils.getEycaDataExportForUpdate().getFirst();
        entity.setStartDate(LocalDate.of(2026, Month.JANUARY, 1));
        entity.setEndDate(LocalDate.of(2026, Month.DECEMBER, 31));
        entity.setCategories("XX");

        assertThrows(IllegalArgumentException.class, () -> converter.toDto(entity));
    }

    private UpdateDiscountRequestEyca toRequestWithCategories(String categories, List<String> categoriesOnEyca) {
        EycaDataExportViewEntity entity = TestUtils.getEycaDataExportForUpdate().getFirst();
        entity.setStartDate(LocalDate.of(2026, Month.JANUARY, 1));
        entity.setEndDate(LocalDate.of(2026, Month.DECEMBER, 31));
        entity.setCategories(categories);
        entity.setEycaCategories(categoriesOnEyca);
        return converter.toDto(entity).getDataExportEyca();
    }
}
