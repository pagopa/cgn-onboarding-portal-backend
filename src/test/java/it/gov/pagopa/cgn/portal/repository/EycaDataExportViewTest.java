package it.gov.pagopa.cgn.portal.repository;

import it.gov.pagopa.cgn.portal.IntegrationAbstractTest;
import it.gov.pagopa.cgn.portal.TestUtils;
import it.gov.pagopa.cgn.portal.enums.AgreementStateEnum;
import it.gov.pagopa.cgn.portal.enums.DiscountCodeTypeEnum;
import it.gov.pagopa.cgn.portal.enums.DiscountStateEnum;
import it.gov.pagopa.cgn.portal.enums.ParamGroupEnum;
import it.gov.pagopa.cgn.portal.enums.ProductCategoryEnum;
import it.gov.pagopa.cgn.portal.enums.SalesChannelEnum;
import it.gov.pagopa.cgn.portal.model.*;
import it.gov.pagopa.cgn.portal.service.AgreementService;
import it.gov.pagopa.cgn.portal.service.DiscountService;
import it.gov.pagopa.cgn.portal.service.ProfileService;
import it.gov.pagopa.cgnonboardingportal.backoffice.model.EntityType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import javax.persistence.EntityManager;
import javax.transaction.Transactional;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("dev")
@Transactional
class EycaDataExportViewTest extends IntegrationAbstractTest {

    private static final String SHOP_INSTRUCTIONS = "Show your EYCA card at the point of sale.";
    private static final String SHOP_INSTRUCTIONS_LOCAL =
            "Per accedere all'agevolazione, mostra la tua carta EYCA presso il punto vendita.";
    private static final String CODE_INSTRUCTIONS =
            "Log in with your EYCA card to retrieve the discount code, then use it on the partner's website.";
    private static final String CODE_INSTRUCTIONS_LOCAL =
            "Accedi con la tua carta EYCA per recuperare il codice sconto, poi usalo sul sito del partner.";
    private static final String LANDING_PAGE_INSTRUCTIONS =
            "Log in with your EYCA card to retrieve the link to the partner's offer.";
    private static final String LANDING_PAGE_INSTRUCTIONS_LOCAL =
            "Accedi con la tua carta EYCA per recuperare il link all'offerta del partner.";
    private static final String BRAND_DESCRIPTION_FALLBACK =
            "Partner of Carta Giovani Nazionale, the Italian youth card.";

    @Autowired
    private EycaDataExportRepository eycaDataExportRepository;

    @Autowired
    private AgreementService agreementService;

    @Autowired
    private ProfileService profileService;

    @Autowired
    private DiscountService discountService;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private ParamRepository paramRepository;

    @Test
    void eycaDataExportView_shouldUseImagePrefixFromParamTable() {
        AgreementEntity agreement = agreementService.createAgreementIfNotExists(
                TestUtils.FAKE_ID,
                EntityType.PRIVATE,
                TestUtils.FAKE_ORGANIZATION_NAME
        );
        agreement.setImageUrl("test-images/sample-image.jpg");
        agreementRepository.save(agreement);
        
        ProfileEntity profile = TestUtils.createSampleProfileEntity(agreement, SalesChannelEnum.OFFLINE, null);
        profileService.createProfile(profile, agreement.getId());

        DiscountEntity discount = TestUtils.createSampleDiscountEntity(agreement);
        discount.setState(DiscountStateEnum.PUBLISHED);
        discount.setVisibleOnEyca(true);
        discount.setStartDate(LocalDate.now().minusDays(1));
        discount.setEndDate(LocalDate.now().plusDays(30));
        discount = discountService.createDiscount(agreement.getId(), discount).getDiscountEntity();
        agreement.setState(AgreementStateEnum.ACTIVE);
        agreementRepository.save(agreement);

        entityManager.flush();

        List<EycaDataExportViewEntity> results = eycaDataExportRepository.findAll();

        assertFalse(results.isEmpty(), "View should return at least one record");

        DiscountEntity finalDiscount = discount;
        EycaDataExportViewEntity entity = results.stream()
                                                 .filter(e -> e.getDiscountId().equals(finalDiscount.getId()))
                                                 .findFirst()
                                                 .orElse(null);
        
        assertNotNull(entity, "Should find entity for the created discount");
        
        ParamEntity paramEntity = paramRepository.findByParamGroupAndParamKey(ParamGroupEnum.SEND_DISCOUNTS_EYCA_JOB, "prefix_image_source__web")
                .orElseThrow(() -> new AssertionError("Param prefix_image_source__web should exist"));
        
        String expectedImage = paramEntity.getParamValue() + "test-images/sample-image.jpg";
        assertEquals(expectedImage, entity.getImage(), "Image URL should be correctly composed of prefix + image_url");
    }

    @Test
    void eycaDataExportView_shopDiscount_separatesTextsAndUsesShopInstructions() {
        AgreementEntity agreement = createAgreementWithProfile(SalesChannelEnum.OFFLINE, null);
        DiscountEntity discount = saveVisibleDiscount(TestUtils.createSampleDiscountEntity(agreement));

        EycaDataExportViewEntity row = findExportRow(discount);

        assertEquals("discount_description_en", row.getText());
        assertEquals("discount_description", row.getTextLocal());
        assertEquals("discount_condition_en", row.getTermsAndConditions());
        assertEquals("discount_condition", row.getTermsAndConditionsLocal());
        assertEquals(SHOP_INSTRUCTIONS, row.getInstructions());
        assertEquals(SHOP_INSTRUCTIONS_LOCAL, row.getInstructionsLocal());
        assertEquals("A Description EN", row.getBrandDescription());
        assertEquals("A Description", row.getBrandDescriptionLocal());
        assertEquals("https://www.pagopa.gov.it/", row.getWeb());
    }

    @Test
    void eycaDataExportView_staticCodeDiscount_usesCodeInstructions() {
        AgreementEntity agreement = createAgreementWithProfile(SalesChannelEnum.ONLINE, DiscountCodeTypeEnum.STATIC);
        DiscountEntity discount = saveVisibleDiscount(TestUtils.createSampleDiscountEntityWithStaticCode(agreement,
                                                                                                         "STATIC_CODE"));

        EycaDataExportViewEntity row = findExportRow(discount);

        assertEquals(CODE_INSTRUCTIONS, row.getInstructions());
        assertEquals(CODE_INSTRUCTIONS_LOCAL, row.getInstructionsLocal());
    }

    @Test
    void eycaDataExportView_bucketDiscount_usesCodeInstructions() {
        AgreementEntity agreement = createAgreementWithProfile(SalesChannelEnum.ONLINE, DiscountCodeTypeEnum.BUCKET);
        DiscountEntity bucketDiscount = TestUtils.createSampleDiscountEntity(agreement);
        bucketDiscount.setStaticCode(null);
        DiscountEntity discount = saveVisibleDiscount(bucketDiscount);

        EycaDataExportViewEntity row = findExportRow(discount);

        assertEquals(CODE_INSTRUCTIONS, row.getInstructions());
        assertEquals(CODE_INSTRUCTIONS_LOCAL, row.getInstructionsLocal());
    }

    @Test
    void eycaDataExportView_landingPageDiscount_usesLandingPageInstructions() {
        AgreementEntity agreement = createAgreementWithProfile(SalesChannelEnum.ONLINE,
                                                               DiscountCodeTypeEnum.LANDINGPAGE);
        DiscountEntity discount = saveVisibleDiscount(TestUtils.createSampleDiscountEntityWithLandingPage(agreement,
                                                                                                          "https://www.contoso.com/lp",
                                                                                                          "https://www.contoso.com/lpe",
                                                                                                          "referrer"));

        EycaDataExportViewEntity row = findExportRow(discount);

        assertEquals(LANDING_PAGE_INSTRUCTIONS, row.getInstructions());
        assertEquals(LANDING_PAGE_INSTRUCTIONS_LOCAL, row.getInstructionsLocal());
    }

    @Test
    void eycaDataExportView_unexpectedCodeType_fallsBackToShopInstructions() {
        AgreementEntity agreement = createAgreementWithProfile(SalesChannelEnum.OFFLINE, DiscountCodeTypeEnum.API);
        DiscountEntity discount = saveVisibleDiscount(TestUtils.createSampleDiscountEntity(agreement));

        EycaDataExportViewEntity row = findExportRow(discount);

        assertEquals(SHOP_INSTRUCTIONS, row.getInstructions());
        assertEquals(SHOP_INSTRUCTIONS_LOCAL, row.getInstructionsLocal());
    }

    @Test
    void eycaDataExportView_missingDescriptionAndConditions_useFallbacks() {
        AgreementEntity agreement = createAgreementWithProfile(SalesChannelEnum.OFFLINE, null);
        DiscountEntity withoutTexts = TestUtils.createSampleDiscountEntity(agreement);
        withoutTexts.setDescription(null);
        withoutTexts.setDescriptionEn(null);
        withoutTexts.setDescriptionDe(null);
        withoutTexts.setCondition(null);
        withoutTexts.setConditionEn(null);
        withoutTexts.setConditionDe(null);
        DiscountEntity discount = saveVisibleDiscount(withoutTexts);

        EycaDataExportViewEntity row = findExportRow(discount);

        assertEquals("discount_name_en", row.getText());
        assertEquals("discount_name", row.getTextLocal());
        assertEquals("Valid until " + discount.getEndDate().format(DateTimeFormatter.ISO_LOCAL_DATE) + ".",
                     row.getTermsAndConditions());
        assertEquals("Valido fino al " + discount.getEndDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) +
                     ".", row.getTermsAndConditionsLocal());
    }

    @Test
    void eycaDataExportView_dashValues_areTreatedAsEmpty() {
        AgreementEntity agreement = agreementService.createAgreementIfNotExists(TestUtils.FAKE_ID,
                                                                                EntityType.PRIVATE,
                                                                                TestUtils.FAKE_ORGANIZATION_NAME);
        ProfileEntity profile = TestUtils.createSampleProfileEntity(agreement, SalesChannelEnum.OFFLINE, null);
        profile.setDescriptionEn("-");
        profileService.createProfile(profile, agreement.getId());
        DiscountEntity withDashes = TestUtils.createSampleDiscountEntity(agreement);
        withDashes.setNameEn("-");
        withDashes.setDescriptionEn("-");
        withDashes.setConditionEn("-");
        DiscountEntity discount = saveVisibleDiscount(withDashes);

        EycaDataExportViewEntity row = findExportRow(discount);

        assertEquals("-", row.getText());
        assertEquals("Valid until " + discount.getEndDate().format(DateTimeFormatter.ISO_LOCAL_DATE) + ".",
                     row.getTermsAndConditions());
        assertEquals(BRAND_DESCRIPTION_FALLBACK, row.getBrandDescription());
        assertEquals("A Description", row.getBrandDescriptionLocal());
    }

    @Test
    void eycaDataExportView_missingWebsite_usesFallbackFromParamTable() {
        EycaDataExportViewEntity row = findExportRowWithWebsite(null);

        assertEquals(fallbackWeb(), row.getWeb());
    }

    @Test
    void eycaDataExportView_blankWebsite_usesFallbackFromParamTable() {
        EycaDataExportViewEntity row = findExportRowWithWebsite("   ");

        assertEquals(fallbackWeb(), row.getWeb());
    }

    @Test
    void eycaDataExportView_websiteWithoutScheme_getsHttps() {
        EycaDataExportViewEntity row = findExportRowWithWebsite(" www.example.org ");

        assertEquals("https://www.example.org", row.getWeb());
    }

    @Test
    void eycaDataExportView_websiteWithHttpScheme_isKept() {
        EycaDataExportViewEntity row = findExportRowWithWebsite("http://example.org");

        assertEquals("http://example.org", row.getWeb());
    }

    private EycaDataExportViewEntity findExportRowWithWebsite(String websiteUrl) {
        AgreementEntity agreement = agreementService.createAgreementIfNotExists(TestUtils.FAKE_ID,
                                                                                EntityType.PRIVATE,
                                                                                TestUtils.FAKE_ORGANIZATION_NAME);
        ProfileEntity profile = TestUtils.createSampleProfileEntity(agreement, SalesChannelEnum.OFFLINE, null);
        profile.setWebsiteUrl(websiteUrl);
        profileService.createProfile(profile, agreement.getId());
        DiscountEntity discount = saveVisibleDiscount(TestUtils.createSampleDiscountEntity(agreement));
        return findExportRow(discount);
    }

    private String fallbackWeb() {
        return paramRepository.findByParamGroupAndParamKey(ParamGroupEnum.SEND_DISCOUNTS_EYCA_JOB, "fallback_web")
                              .orElseThrow(() -> new AssertionError("Param fallback_web should exist"))
                              .getParamValue();
    }

    @Test
    void eycaDataExportView_categories_followConversionTableWithoutDuplicates() {
        AgreementEntity agreement = createAgreementWithProfile(SalesChannelEnum.OFFLINE, null);
        DiscountEntity homeAndTelephony = saveVisibleDiscount(withCategories(agreement,
                                                                             ProductCategoryEnum.HOME,
                                                                             ProductCategoryEnum.TELEPHONY_AND_INTERNET));
        DiscountEntity jobOffers = saveVisibleDiscount(withCategories(agreement, ProductCategoryEnum.JOB_OFFERS));
        DiscountEntity culture = saveVisibleDiscount(withCategories(agreement,
                                                                    ProductCategoryEnum.CULTURE_AND_ENTERTAINMENT));
        DiscountEntity health = saveVisibleDiscount(withCategories(agreement, ProductCategoryEnum.HEALTH));
        DiscountEntity travelling = saveVisibleDiscount(withCategories(agreement, ProductCategoryEnum.TRAVELLING));

        assertEquals("SH,SV", findExportRow(homeAndTelephony).getCategories());
        assertEquals("LR,SV", findExportRow(jobOffers).getCategories());
        assertEquals("CU,ET,FD,FS,GO", findExportRow(culture).getCategories());
        assertEquals("HB,HE", findExportRow(health).getCategories());
        assertEquals("HT,TT", findExportRow(travelling).getCategories());
    }

    private AgreementEntity createAgreementWithProfile(SalesChannelEnum salesChannel,
                                                       DiscountCodeTypeEnum discountCodeType) {
        AgreementEntity agreement = agreementService.createAgreementIfNotExists(TestUtils.FAKE_ID,
                                                                                EntityType.PRIVATE,
                                                                                TestUtils.FAKE_ORGANIZATION_NAME);
        ProfileEntity profile = TestUtils.createSampleProfileEntity(agreement, salesChannel, discountCodeType);
        profileService.createProfile(profile, agreement.getId());
        return agreement;
    }

    private DiscountEntity withCategories(AgreementEntity agreement, ProductCategoryEnum... categories) {
        DiscountEntity discount = TestUtils.createSampleDiscountEntityWithoutProduct(agreement);
        List<DiscountProductEntity> products = new ArrayList<>();
        for (ProductCategoryEnum category : categories) {
            DiscountProductEntity product = new DiscountProductEntity();
            product.setProductCategory(category);
            product.setDiscount(discount);
            products.add(product);
        }
        discount.setProducts(products);
        return discount;
    }

    private DiscountEntity saveVisibleDiscount(DiscountEntity discount) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        discount.setState(DiscountStateEnum.PUBLISHED);
        discount.setVisibleOnEyca(true);
        discount.setStartDate(today.minusDays(1));
        discount.setEndDate(today.plusDays(30));
        return discountRepository.save(discount);
    }

    private EycaDataExportViewEntity findExportRow(DiscountEntity discount) {
        entityManager.flush();
        List<EycaDataExportViewEntity> results = eycaDataExportRepository.findAll();
        return results.stream()
                      .filter(e -> discount.getId().equals(e.getDiscountId()))
                      .findFirst()
                      .orElseThrow(() -> new AssertionError("Discount " + discount.getId() + " not found in the view"));
    }
}
