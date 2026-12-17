package it.gov.pagopa.cgn.portal.service;


import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.util.StandardCharset;
import it.gov.pagopa.cgn.portal.IntegrationAbstractTest;
import it.gov.pagopa.cgn.portal.TestUtils;
import it.gov.pagopa.cgn.portal.config.ConfigProperties;
import it.gov.pagopa.cgn.portal.converter.DataExportEycaWrapperConverter;
import it.gov.pagopa.cgn.portal.converter.DeleteDataExportEycaWrapperConverter;
import it.gov.pagopa.cgn.portal.converter.UpdateDataExportEycaWrapperConverter;
import it.gov.pagopa.cgn.portal.converter.referent.DataExportEycaWrapper;
import it.gov.pagopa.cgn.portal.email.EmailNotificationFacade;
import it.gov.pagopa.cgn.portal.enums.DiscountCodeTypeEnum;
import it.gov.pagopa.cgn.portal.exception.CGNException;
import it.gov.pagopa.cgn.portal.exception.EycaAuthenticationException;
import it.gov.pagopa.cgn.portal.exception.EycaRateLimitInterruptedException;
import it.gov.pagopa.cgn.portal.facade.ParamFacade;
import it.gov.pagopa.cgn.portal.enums.DiscountStateEnum;
import it.gov.pagopa.cgn.portal.model.AgreementEntity;
import it.gov.pagopa.cgn.portal.model.DiscountEntity;
import it.gov.pagopa.cgn.portal.model.EycaDataExportViewEntity;
import it.gov.pagopa.cgn.portal.repository.AgreementRepository;
import it.gov.pagopa.cgn.portal.repository.DiscountRepository;
import it.gov.pagopa.cgn.portal.repository.EycaDataExportRepository;
import it.gov.pagopa.cgn.portal.scheduler.SendDiscountsToEycaJob;
import it.gov.pagopa.cgnonboardingportal.backoffice.model.EntityType;
import it.gov.pagopa.cgnonboardingportal.eycadataexport.api.EycaApi;
import it.gov.pagopa.cgnonboardingportal.eycadataexport.client.ApiClient;
import it.gov.pagopa.cgnonboardingportal.eycadataexport.model.*;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import javax.mail.Message.RecipientType;
import javax.mail.MessagingException;
import javax.mail.Session;
import javax.mail.internet.InternetAddress;
import javax.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.Month;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("dev")
class EycaExportServiceTest
        extends IntegrationAbstractTest {

    @Autowired
    private ObjectMapper applicationObjectMapper;

    private EycaApi eycaApiMock;
    private EycaDataExportRepository eycaDataExportRepository;
    private ExportService exportService;
    private ExportService exportServiceMock;
    private EycaExportService eycaExportServiceMock;
    private EycaExportService eycaExportService;

    private ConfigProperties configProperties;
    private EmailNotificationFacade emailNotificationFacade;
    private ParamFacade paramFacade;
    private PlatformTransactionManager transactionManager;
    private AgreementEntity agreement;
    private EycaImageSizeReader imageSizeReader;

    private static final long CONFORMING_IMAGE_BYTES = 500_000L;

    @BeforeEach
    void init() {
        Properties sessionProperties = new Properties();
        sessionProperties.put("mail.transport.protocol", "smtp");
        sessionProperties.put("mail.smtp.port", 25);
        sessionProperties.put("mail.smtp.starttls.enable", "true");
        sessionProperties.put("mail.smtp.auth", "true");

        Session s = Session.getDefaultInstance(sessionProperties);
        MimeMessage expectedMimeMessage = new MimeMessage(s);

        try {
            expectedMimeMessage.setFrom("aa@bb.cc");
            expectedMimeMessage.setRecipient(RecipientType.TO, new InternetAddress("aa@bb.cc"));
            expectedMimeMessage.setSubject("test");
            expectedMimeMessage.setText("questa è una test", StandardCharset.UTF_8.name());

        } catch (MessagingException e) {
            System.out.println(e.getMessage());
        }

        JavaMailSender javaMailSenderMock = mock(JavaMailSender.class);
        when(javaMailSenderMock.createMimeMessage()).thenReturn(expectedMimeMessage);

        agreement = agreementService.createAgreementIfNotExists(TestUtils.FAKE_ID,
                                                                EntityType.PRIVATE,
                                                                TestUtils.FAKE_ORGANIZATION_NAME);

        eycaDataExportRepository = mock(EycaDataExportRepository.class);
        AgreementRepository agreementRepository = mock(AgreementRepository.class);
        discountRepository = mock(DiscountRepository.class);

        configProperties = mock(ConfigProperties.class);
        paramFacade = mock(ParamFacade.class);
        transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        eycaApiMock = mock(EycaApi.class);
        ApiClient apiClientMock = mock(ApiClient.class);
        when(eycaApiMock.getApiClient()).thenReturn(apiClientMock);

        eycaExportService = new EycaExportService(eycaApiMock, configProperties, paramFacade);

        DataExportEycaWrapperConverter dataExportEycaConverter = new DataExportEycaWrapperConverter();
        UpdateDataExportEycaWrapperConverter updateDataExportEycaConverter = new UpdateDataExportEycaWrapperConverter();
        DeleteDataExportEycaWrapperConverter deleteDataExportEycaConverter = new DeleteDataExportEycaWrapperConverter();

        emailNotificationFacade = mock(EmailNotificationFacade.class);

        eycaExportServiceMock = mock(EycaExportService.class);
        exportServiceMock = mock(ExportService.class);
        imageSizeReader = mock(EycaImageSizeReader.class);
        when(imageSizeReader.contentLength(anyString())).thenReturn(OptionalLong.of(CONFORMING_IMAGE_BYTES));

        exportService = new ExportService(agreementRepository,
                                          discountRepository,
                                          eycaDataExportRepository,
                                          configProperties,
                                          eycaExportServiceMock,
                                          dataExportEycaConverter,
                                          updateDataExportEycaConverter,
                                          deleteDataExportEycaConverter,
                                          emailNotificationFacade,
                                          imageSizeReader,
                                          transactionManager);

    }


    private void initMockitoPreconditions() {
        when(configProperties.getEycaExportEnabled()).thenReturn(true);
        when(configProperties.getEycaNotAllowedDiscountModes()).thenReturn("mode0, mode1, mode2");
        when(eycaApiMock.authentication())
               .thenReturn(TestUtils.getAuthResponseEyca(
                       AuthResponseApiResponseEyca.ErrorEnum.NUMBER_0,
                       1,
                       "057c086f78cb1464c086e2cfa848cfa9a0cbfff4397452d9676e66ca8783587ab306a8e7f2bcb857c1062ab51484bcffdd6589c42e3aa373bdc76cc3ec03de86"));
    }

    @Test
    void sendCreateEycaDiscounts_OK() {
        initMockitoPreconditions();

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForCreate());

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponse();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaApiMock, times(1)).getApiClient();
    }

    @Test
    void sendCreateEycaDiscounts_WithValidResponse_UpdatesEntityAndWrapper_OK() {
        initMockitoPreconditions();

        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity.setId(1L);

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForCreate());
        when(discountRepository.findById(1L)).thenReturn(Optional.of(discountEntity));

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponseWithCcdbId();

        doNothing().when(eycaExportServiceMock).authenticateOnEyca();
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(TestUtils.getListApiResponseEycaEmpty());
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        exportService.sendDiscountsToEyca();

        verify(discountRepository, times(1)).findById(1L);
        verify(discountRepository, times(1)).save(any(DiscountEntity.class));
    }

    @Test
    void sendCreateEycaDiscounts_InvalidCategory_SkipsOnlyThatDiscount() {
        initMockitoPreconditions();

        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity.setId(1L);

        EycaDataExportViewEntity validEntity = TestUtils.getEycaDataExportForCreate().getFirst();
        EycaDataExportViewEntity invalidEntity = TestUtils.getEycaDataExportForCreate().getFirst();
        invalidEntity.setId(2L);
        invalidEntity.setDiscountId(2L);
        invalidEntity.setCategories("XX");

        when(eycaDataExportRepository.findAll()).thenReturn(new ArrayList<>(List.of(validEntity, invalidEntity)));
        when(discountRepository.findById(1L)).thenReturn(Optional.of(discountEntity));

        doNothing().when(eycaExportServiceMock).authenticateOnEyca();
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(TestUtils.getListApiResponseEycaEmpty());
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(TestUtils.getApiResponseWithCcdbId());

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(1)).createDiscount(any(CreateDiscountRequestEyca.class), anyString());
        verify(discountRepository, times(1)).findById(1L);
        verify(discountRepository, never()).findById(2L);
        verify(emailNotificationFacade, never()).notifyAdminForJobEycaFailure(anyString());
    }

    @Test
    void getCcdbIdOnEyca_searchResponseWithoutApiResponse_throwsCGNException() {
        when(eycaExportServiceMock.searchDiscount(any(), anyString(), anyBoolean())).thenReturn(new SearchResponseEyca());
        SearchDiscountRequestEyca request = new SearchDiscountRequestEyca();

        assertThrows(CGNException.class, () -> exportService.getCcdbIdOnEyca(request));
    }

    @Test
    void convertToSearchDataExportEyca_serializedRequestHasNoAccessibilityFilter() throws Exception {
        EycaDataExportViewEntity entity = TestUtils.getEycaDataExportForUpdate().getFirst();

        SearchDiscountRequestEyca request = exportService.convertToSearchDataExportEyca(entity);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        JsonNode body = objectMapper.readTree(objectMapper.writeValueAsString(request));

        assertEquals("1234", body.path("id").asText());
        assertEquals(1, body.path("live").asInt());
        assertFalse(body.has("accessibility"));
    }

    @Test
    void createRequest_serializedWithApplicationObjectMapper_hasAllMandatoryFieldsAndIsoExpiryDate() throws Exception {
        EycaDataExportViewEntity entity = withEyca23ContentFields(TestUtils.getEycaDataExportForCreate().getFirst());

        CreateDiscountRequestEyca request = new DataExportEycaWrapperConverter().toDto(entity).getDataExportEyca();
        JsonNode body = applicationObjectMapper.readTree(applicationObjectMapper.writeValueAsString(request));

        List.of("vendor", "name", "text", "brand_description", "instructions", "terms_and_conditions", "web")
            .forEach(field -> assertFalse(body.path(field).asText().isBlank(), field));
        assertEquals("2027-04-30", body.path("expiry_date").asText());
    }

    @Test
    void updateRequest_serializedWithApplicationObjectMapper_hasIsoExpiryDate() throws Exception {
        EycaDataExportViewEntity entity = withEyca23ContentFields(TestUtils.getEycaDataExportForUpdate().getFirst());
        entity.setStartDate(LocalDate.of(2026, Month.JANUARY, 1));

        UpdateDiscountRequestEyca request = new UpdateDataExportEycaWrapperConverter().toDto(entity)
                                                                                      .getDataExportEyca();
        JsonNode body = applicationObjectMapper.readTree(applicationObjectMapper.writeValueAsString(request));

        assertEquals("2027-04-30", body.path("expiry_date").asText());
        assertEquals("instructions_en", body.path("instructions").asText());
    }

    private EycaDataExportViewEntity withEyca23ContentFields(EycaDataExportViewEntity entity) {
        entity.setTermsAndConditions("terms_en");
        entity.setTermsAndConditionsLocal("terms_it");
        entity.setInstructions("instructions_en");
        entity.setInstructionsLocal("instructions_it");
        entity.setBrandDescription("brand_en");
        entity.setBrandDescriptionLocal("brand_it");
        entity.setEndDate(LocalDate.of(2027, Month.APRIL, 30));
        return entity;
    }

    @Test
    void sendUpdateEycaDiscountsListEmpty_OK() {
        initMockitoPreconditions();

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForUpdate());

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponse();

        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();

        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(1))
               .searchDiscount(any(SearchDiscountRequestEyca.class),
                               anyString(),
                               any(Boolean.class));
    }

    @Test
    void sendEycaDiscountsListEmpty_OK() {
        initMockitoPreconditions();

        List<EycaDataExportViewEntity> eycaDataExportViewEntityList = Collections.emptyList();

        when(eycaDataExportRepository.findAll()).thenReturn(eycaDataExportViewEntityList);

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponse();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        exportService.sendDiscountsToEyca();

        verify(eycaApiMock, times(1)).getApiClient();
    }

    @Test
    void sendCreateEycaDiscountsPartialResponse0_OK() {
        initMockitoPreconditions();

        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getRealDataList());
        when(discountRepository.findById(500L)).thenReturn(Optional.of(discountEntity));

        DiscountResponseEyca apiResponseEyca =TestUtils.getIncompleteApiResponse_0();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);
        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaExportServiceMock, times(2))
               .searchDiscount(any(SearchDiscountRequestEyca.class),
                               anyString(),
                               any(Boolean.class));

    }

    @Test
    void sendCreateEycaDiscountsPartialResponse1_OK() {
        initMockitoPreconditions();
        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getRealDataList());
        when(discountRepository.findById(500L)).thenReturn(Optional.of(discountEntity));

        DiscountResponseEyca apiResponseEyca =TestUtils.getIncompleteApiResponse_1();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);
        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaExportServiceMock, times(2))
               .searchDiscount(any(SearchDiscountRequestEyca.class),
                               anyString(),
                               any(Boolean.class));
    }

    @Test
    void sendCreateEycaDiscountsPartialResponse2_OK() {
        initMockitoPreconditions();
        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getRealDataList());
        when(discountRepository.findById(500L)).thenReturn(Optional.of(discountEntity));

        DiscountResponseEyca apiResponseEyca =TestUtils.getIncompleteApiResponse_2();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);
        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaExportServiceMock, times(2))
               .searchDiscount(any(SearchDiscountRequestEyca.class),
                               anyString(),
                               any(Boolean.class));
    }


    @Test
    void sendEycaDiscountsWithRealData_OK() {
        initMockitoPreconditions();
        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);
        when(discountRepository.findById(500L)).thenReturn(Optional.of(discountEntity));

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getRealDataList());

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponse();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);
        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaExportServiceMock, times(2))
               .searchDiscount(any(SearchDiscountRequestEyca.class),
                               anyString(),
                               any(Boolean.class));
    }


    @Test
    void sendDeleteEycaDiscounts_OK() {
        initMockitoPreconditions();

        DiscountEntity discountEntity1 = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity1.setEycaUpdateId("ce00958658596");
        when(discountRepository.findByEycaUpdateId("ce00958658596")).thenReturn(Optional.of(discountEntity1));

        DiscountEntity discountEntity2 = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity2.setEycaUpdateId("ce00958999596");
        when(discountRepository.findByEycaUpdateId("ce00958999596")).thenReturn(Optional.of(discountEntity2));

        when(eycaDataExportRepository.findAll())
               .thenReturn(TestUtils.getTobeDeletedEycaDataExportViewEntityList());

        DeleteDiscountResponseEyca apiResponseEyca = TestUtils.getDeleteApiResponse();

        when(eycaApiMock.deleteDiscount(any(IdRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaDataExportRepository, times(1)).findAll();
    }


    @Test
    void sendEycaDiscountsWithRealDataThrowsException_OK() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getRealDataList());

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenThrow(RestClientException.class);

        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenThrow(RestClientException.class);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();

        verify(eycaDataExportRepository, times(1)).findAll();
    }


    @Test
    void deleteEycaDiscountsThrowsException() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll())
               .thenReturn(TestUtils.getTobeDeletedEycaDataExportViewEntityList());

        when(eycaApiMock.deleteDiscount(any(IdRequestEyca.class), anyString()))
               .thenThrow(RestClientException.class);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaExportServiceMock, times(2))
               .deleteDiscount(any(IdRequestEyca.class), anyString());
    }

    @Test
    void deleteEycaDiscountsRsponseNull_OK() {
        initMockitoPreconditions();
        DiscountEntity discountEntity1 = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity1.setEycaUpdateId("ce00958658596");
        when(discountRepository.findByEycaUpdateId("ce00958658596")).thenReturn(Optional.of(discountEntity1));

        DiscountEntity discountEntity2 = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity2.setEycaUpdateId("ce00958999596");
        when(discountRepository.findByEycaUpdateId("ce00958999596")).thenReturn(Optional.of(discountEntity2));

        when(eycaDataExportRepository.findAll())
               .thenReturn(TestUtils.getTobeDeletedEycaDataExportViewEntityList());

        when(eycaApiMock.deleteDiscount(any(IdRequestEyca.class), anyString()))
               .thenReturn(null);

        exportService.sendDiscountsToEyca();
        verify(eycaDataExportRepository, times(1)).findAll();
    }


    @Test
    void sendCreateEycaDiscountsResponse_OK() {
        initMockitoPreconditions();

        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity.setId(1L);
        discountEntity.setState(DiscountStateEnum.PUBLISHED);
        discountEntity.setVisibleOnEyca(true);
        discountEntity.setEycaUpdateId("c34020231110173110208108");

        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportViewEntityListFromCSV());

        when(discountRepository.findByEycaUpdateId("c34020231110173110208108"))
               .thenReturn(Optional.of(discountEntity));

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(null);
        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(null);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaApiMock, times(1)).getApiClient();
    }

    @Test
    void sendCreateEycaDiscountsData_OK() {
        initMockitoPreconditions();

        when(eycaDataExportRepository.findAll()).thenReturn(new ArrayList<>());

        exportService.sendDiscountsToEyca();
        verify(eycaDataExportRepository, times(1)).findAll();
    }


    @Test
    void listViewEntityEmptyReturn_OK() {
        initMockitoPreconditions();

        when(configProperties.getEycaExportEnabled()).thenReturn(true);
        when(configProperties.getEycaNotAllowedDiscountModes()).thenReturn("mode0, mode1, mode2");
        when(eycaDataExportRepository.findAll()).thenReturn(new ArrayList<>());

        exportService.sendDiscountsToEyca();
        verify(eycaDataExportRepository, times(1)).findAll();
    }


    @Test
    void listLANDINGPAGEwithREFERENTReturn_OK() {
        initMockitoPreconditions();

        when(configProperties.getEycaExportEnabled()).thenReturn(true);
        when(configProperties.getEycaNotAllowedDiscountModes()).thenReturn("mode0, mode1, mode2");
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getListWIthLandingPageAndReferent());

        exportService.sendDiscountsToEyca();
        verify(eycaDataExportRepository, times(1)).findAll();
    }

    @Test
    void listWithNoDiscountType_OK() {
        initMockitoPreconditions();

        when(configProperties.getEycaExportEnabled()).thenReturn(true);
        when(configProperties.getEycaNotAllowedDiscountModes()).thenReturn("mode0, mode1, mode2");
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getListWIthNoDiscountype());

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaExportServiceMock, times(1))
               .searchDiscount(any(SearchDiscountRequestEyca.class),
                               anyString(),
                               any(Boolean.class));
    }


    @Test
    void sendEycaDiscounts_KO() {
        when(configProperties.getEycaExportEnabled()).thenReturn(true);

        when(configProperties.getEycaNotAllowedDiscountModes()).thenReturn("mode0, mode1, mode2");
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportViewEntityList());
        doThrow(new EycaAuthenticationException("EYCA authentication failed - code: 30, text: Invalid credentials"))
               .when(eycaExportServiceMock).authenticateOnEyca();

        exportService.sendDiscountsToEyca();

        verify(eycaDataExportRepository, times(1)).findAll();
        verify(eycaExportServiceMock, never()).searchDiscount(any(), anyString(), anyBoolean());
        verify(eycaExportServiceMock, never()).createDiscount(any(), anyString());
        verify(emailNotificationFacade, times(1)).notifyAdminForJobEycaFailure(contains("EycaAuthenticationException"));
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(anyList(), anyInt(), anyInt(), anyInt(), anyList(), anyList());
    }

    @Test
    void sendEycaDiscounts_Exception() {
        when(configProperties.getEycaExportEnabled()).thenReturn(true);

        when(configProperties.getEycaNotAllowedDiscountModes()).thenReturn("mode0, mode1, mode2");
        when(eycaDataExportRepository.findAll()).thenReturn(null);

        exportService.sendDiscountsToEyca();
        verify(eycaDataExportRepository, times(1)).findAll();
    }

    @Test
    void syncEycaUpdateIdOnEyca_RestClientException() {
        when(configProperties.getEycaExportEnabled()).thenReturn(true);
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportViewEntityList());
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenThrow(RestClientException.class);
        when(eycaApiMock.authentication())
               .thenReturn(TestUtils.getAuthResponseEyca(
                       AuthResponseApiResponseEyca.ErrorEnum.NUMBER_0,
                       1,
                       "057c086f78cb1464c086e2cfa848cfa9a0cbfff4397452d9676e66ca8783587ab306a8e7f2bcb857c1062ab51484bcffdd6589c42e3aa373bdc76cc3ec03de86"));

        exportService.sendDiscountsToEyca();

        verify(eycaApiMock, times(1)).getApiClient();
    }

    private static HttpClientErrorException tooManyRequests(String retryAfter) {
        HttpHeaders headers = new HttpHeaders();
        if (retryAfter != null) {
            headers.add("Retry-After", retryAfter);
        }
        return HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", headers, new byte[0], null);
    }

    @Test
    void searchDiscount_retriesOn429AndSucceeds() {
        when(paramFacade.getEycaRateLimitMaxRetries()).thenReturn(2);
        EycaExportService spyService = spy(new EycaExportService(eycaApiMock, configProperties, paramFacade));
        doNothing().when(spyService).sleep(anyLong());
        SearchResponseEyca resp= TestUtils.getSearchApiResponseEyca();
        when(eycaApiMock.searchDiscount(any(), any())).thenThrow(tooManyRequests("1")).thenReturn(resp);

        SearchResponseEyca result= spyService.searchDiscount(TestUtils.createEmptySearchDataExportEyca(), "json", false);

        assertNotNull(result);
        verify(eycaApiMock, times(2)).searchDiscount(any(), any());
        verify(spyService).sleep(1000L);
        verify(paramFacade).getEycaRateLimitMaxRetries();
    }

    @Test
    void listDiscounts_success_doesNotReadRetryPolicy() {
        when(eycaApiMock.listDiscount(any(), any())).thenReturn(TestUtils.getListApiResponseEyca());

        assertNotNull(eycaExportService.listDiscounts(1, 1000, "json"));

        verify(paramFacade, never()).getEycaRateLimitMaxRetries();
    }

    @Test
    void listDiscounts_429persists_throwsAfterMaxRetries() {
        when(paramFacade.getEycaRateLimitMaxRetries()).thenReturn(2);
        when(paramFacade.getEycaRateLimitWaitMs()).thenReturn(10L);
        EycaExportService spyService = spy(new EycaExportService(eycaApiMock, configProperties, paramFacade));
        doNothing().when(spyService).sleep(anyLong());
        when(eycaApiMock.listDiscount(any(), any())).thenThrow(tooManyRequests(null));

        assertThrows(HttpClientErrorException.TooManyRequests.class,
                                () -> spyService.listDiscounts(1, 1000, "json"));

        verify(eycaApiMock, times(3)).listDiscount(any(), any());
        verify(spyService, times(2)).sleep(10L);
    }

    @Test
    void retryAfter_isAlwaysRespected() {
        when(paramFacade.getEycaRateLimitMaxRetries()).thenReturn(1);
        EycaExportService spyService = spy(new EycaExportService(eycaApiMock, configProperties, paramFacade));
        doNothing().when(spyService).sleep(anyLong());
        when(eycaApiMock.listDiscount(any(), any()))
               .thenThrow(tooManyRequests("30"))
               .thenReturn(TestUtils.getListApiResponseEyca());

        assertNotNull(spyService.listDiscounts(1, 1000, "json"));

        verify(spyService).sleep(30_000L);
    }

    @Test
    void rateLimit_withoutResponseHeaders_usesConfiguredWait() {
        when(paramFacade.getEycaRateLimitMaxRetries()).thenReturn(1);
        when(paramFacade.getEycaRateLimitWaitMs()).thenReturn(7L);
        EycaExportService spyService = spy(new EycaExportService(eycaApiMock, configProperties, paramFacade));
        doNothing().when(spyService).sleep(anyLong());
        HttpClientErrorException noHeaders = HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS,
                                                                           "Too Many Requests",
                                                                           null,
                                                                           new byte[0],
                                                                           null);
        when(eycaApiMock.listDiscount(any(), any())).thenThrow(noHeaders)
                                                    .thenReturn(TestUtils.getListApiResponseEyca());

        assertNotNull(spyService.listDiscounts(1, 1000, "json"));

        verify(spyService).sleep(7L);
    }

    @Test
    void rateLimit_unparseableRetryAfter_usesConfiguredWait() {
        when(paramFacade.getEycaRateLimitMaxRetries()).thenReturn(1);
        when(paramFacade.getEycaRateLimitWaitMs()).thenReturn(7L);
        EycaExportService spyService = spy(new EycaExportService(eycaApiMock, configProperties, paramFacade));
        doNothing().when(spyService).sleep(anyLong());
        when(eycaApiMock.listDiscount(any(), any())).thenThrow(tooManyRequests("Wed, 1 Oct 2026 07:28:00 GMT"))
                                                    .thenReturn(TestUtils.getListApiResponseEyca());

        assertNotNull(spyService.listDiscounts(1, 1000, "json"));

        verify(spyService).sleep(7L);
    }

    @Test
    void sleep_nonPositive_returnsImmediately() {
        assertDoesNotThrow(() -> eycaExportService.sleep(0));
    }

    @Test
    void sleep_positive_waits() {
        assertDoesNotThrow(() -> eycaExportService.sleep(1));
    }

    @Test
    void sleep_interrupted_throwsRateLimitInterruptedExceptionAndKeepsInterruptFlag() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(EycaRateLimitInterruptedException.class, () -> eycaExportService.sleep(10));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void authenticateOnEyca_success_setsSessionCookie() {
        when(eycaApiMock.authentication())
               .thenReturn(TestUtils.getAuthResponseEyca(AuthResponseApiResponseEyca.ErrorEnum.NUMBER_0,
                                                          1,
                                                          "session123"));

        eycaExportService.authenticateOnEyca();

        verify(eycaApiMock.getApiClient()).setApiKey("session123");
    }

    @Test
    void authenticateOnEyca_errorResponse_throwsAuthenticationException() {
        when(eycaApiMock.authentication())
               .thenReturn(TestUtils.getAuthResponseEyca(AuthResponseApiResponseEyca.ErrorEnum.NUMBER_1,
                                                          30,
                                                          "Invalid credentials"));

        EycaAuthenticationException ex = assertThrows(EycaAuthenticationException.class,
                                                      () -> eycaExportService.authenticateOnEyca());
        assertTrue(ex.getMessage().contains("code: 30"));
        verify(eycaApiMock.getApiClient(), never()).setApiKey(anyString());
    }

    @Test
    void authenticateOnEyca_blankSession_throwsAuthenticationException() {
        when(eycaApiMock.authentication())
               .thenReturn(TestUtils.getAuthResponseEyca(AuthResponseApiResponseEyca.ErrorEnum.NUMBER_0, 1, " "));

        assertThrows(EycaAuthenticationException.class, () -> eycaExportService.authenticateOnEyca());
        verify(eycaApiMock.getApiClient(), never()).setApiKey(anyString());
    }

    @Test
    void authenticateOnEyca_nullResponse_throwsAuthenticationException() {
        when(eycaApiMock.authentication()).thenReturn(null);

        assertThrows(EycaAuthenticationException.class, () -> eycaExportService.authenticateOnEyca());
        verify(eycaApiMock.getApiClient(), never()).setApiKey(anyString());
    }

    @Test
    void authenticateOnEyca_nullApiResponse_throwsAuthenticationException() {
        when(eycaApiMock.authentication()).thenReturn(new AuthResponseEyca());

        assertThrows(EycaAuthenticationException.class, () -> eycaExportService.authenticateOnEyca());
        verify(eycaApiMock.getApiClient(), never()).setApiKey(anyString());
    }

    @Test
    void createUpdateDeleteDiscount_delegateToEycaApi() {
        DiscountResponseEyca createResp = new DiscountResponseEyca();
        DiscountResponseEyca updateResp = new DiscountResponseEyca();
        DeleteDiscountResponseEyca deleteResp = new DeleteDiscountResponseEyca();
        CreateDiscountRequestEyca create = new CreateDiscountRequestEyca();
        UpdateDiscountRequestEyca update = new UpdateDiscountRequestEyca();
        IdRequestEyca delete = new IdRequestEyca();
        when(eycaApiMock.createDiscount(create, "json")).thenReturn(createResp);
        when(eycaApiMock.updateDiscount(update, "json")).thenReturn(updateResp);
        when(eycaApiMock.deleteDiscount(delete, "json")).thenReturn(deleteResp);

        assertSame(createResp, eycaExportService.createDiscount(create, "json"));
        assertSame(updateResp, eycaExportService.updateDiscount(update, "json"));
        assertSame(deleteResp, eycaExportService.deleteDiscount(delete, "json"));
    }

    @Test
    void sendDiscountsToEyca_searchRateLimited_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportViewEntityList());
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), anyBoolean()))
               .thenThrow(tooManyRequests(null));

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, never()).listDiscounts(any(), any(), any());
        verify(eycaExportServiceMock, never()).createDiscount(any(), any());
        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_listRateLimited_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForCreate());
        when(eycaExportServiceMock.listDiscounts(any(), any(), any())).thenThrow(tooManyRequests(null));

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, never()).createDiscount(any(), any());
        verify(eycaExportServiceMock, never()).deleteDiscount(any(), any());
        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_createRateLimited_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForCreate());
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(TestUtils.getListApiResponseEycaEmpty());
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenThrow(tooManyRequests(null));

        exportService.sendDiscountsToEyca();

        verify(discountRepository, never()).save(any(DiscountEntity.class));
        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_updateRateLimited_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForUpdate());
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), anyBoolean()))
               .thenReturn(TestUtils.getSearchApiResponseEyca());
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenThrow(tooManyRequests(null));

        exportService.sendDiscountsToEyca();

        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_deleteRateLimited_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getTobeDeletedEycaDataExportViewEntityList());
        when(eycaExportServiceMock.deleteDiscount(any(), any())).thenThrow(tooManyRequests(null));

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(1)).deleteDiscount(any(), any());
        verify(discountRepository, never()).save(any(DiscountEntity.class));
        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_searchInterrupted_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportViewEntityList());
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), anyBoolean()))
               .thenThrow(interruptedWait());

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, never()).listDiscounts(any(), any(), any());
        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_createInterrupted_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForCreate());
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(TestUtils.getListApiResponseEycaEmpty());
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenThrow(interruptedWait());

        exportService.sendDiscountsToEyca();

        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_updateInterrupted_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForUpdate());
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), anyBoolean()))
               .thenReturn(TestUtils.getSearchApiResponseEyca());
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenThrow(interruptedWait());

        exportService.sendDiscountsToEyca();

        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    @Test
    void sendDiscountsToEyca_deleteInterrupted_abortsAndNotifiesFailure() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getTobeDeletedEycaDataExportViewEntityList());
        when(eycaExportServiceMock.deleteDiscount(any(), any())).thenThrow(interruptedWait());

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(1)).deleteDiscount(any(), any());
        verify(emailNotificationFacade).notifyAdminForJobEycaFailure(anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEyca(any(), any(), any(), any(), any(), any());
    }

    private static EycaRateLimitInterruptedException interruptedWait() {
        return new EycaRateLimitInterruptedException("Interrupted while waiting for EYCA rate limit",
                                                     new InterruptedException());
    }

    @Test
    void sendDiscountsToEyca_listRateLimited_notifyFailureErrorIsSwallowed() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getEycaDataExportForCreate());
        when(eycaExportServiceMock.listDiscounts(any(), any(), any())).thenThrow(tooManyRequests(null));
        doThrow(new IllegalStateException("mail down")).when(emailNotificationFacade)
                                                       .notifyAdminForJobEycaFailure(anyString());

        assertDoesNotThrow(() -> exportService.sendDiscountsToEyca());
    }


    @Test
    void sendEycaDiscounts_NotAllowed() {
        when(configProperties.getEycaExportEnabled()).thenReturn(false);

        exportService.sendDiscountsToEyca();
        verify(configProperties, times(1)).getEycaExportEnabled();
    }

    @Test
    void sendEycaDiscounts_NotPresent() {
        when(configProperties.getEycaExportEnabled()).thenReturn(null);

        exportService.sendDiscountsToEyca();
        verify(configProperties, times(1)).getEycaExportEnabled();
    }


    @Test
    void Test_Data_Filter_OK() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getRealDataList());

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponse();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);
        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaApiMock, times(1)).getApiClient();
    }

    @Test
    void Test_SyncEycaUpdateId_OK() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll()).thenReturn(TestUtils.getRealDataListForSync());

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponse();

        when(eycaApiMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);
        when(eycaApiMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);
        when(discountRepository.findByEycaUpdateId(anyString()))
               .thenReturn(TestUtils.getDiscountWithEycaUpdateId(agreement));

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseWithDataEmptyList();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();

        verify(eycaApiMock, times(1)).getApiClient();
    }

    @Test
    void testBuildCsv_shouldReturnNotEmptyResource() {
        List<EycaDataExportViewEntity> entities = TestUtils.getEycaDataExportViewEntityListFromCSV();
        ByteArrayResource resource = exportService.buildEycaCsv(entities);

        String[] lines = new String(resource.getByteArray(), StandardCharsets.UTF_8).split("\r\n");
        assertTrue(lines[0].contains("text_local;terms_and_conditions;terms_and_conditions_local;instructions;" +
                                     "instructions_local;brand_description;brand_description_local;email"));
        assertEquals(entities.size() + 1, lines.length);
    }

    @Test
    void testBuildCsv_containsEyca23ContentFields() {
        EycaDataExportViewEntity entity = withEyca23ContentFields(TestUtils.getEycaDataExportForCreate().getFirst());

        ByteArrayResource resource = exportService.buildEycaCsv(List.of(entity));

        String[] lines = new String(resource.getByteArray(), StandardCharsets.UTF_8).split("\r\n");
        assertTrue(lines[1].contains("terms_en;terms_it;instructions_en;instructions_it;brand_en;brand_it"));
    }

    @Test
    void buildEycaCsv_shouldHandleExceptionAndReturnEmptyResource() {
        ExportService expService = (ExportService) ReflectionTestUtils.getField(backofficeExportFacade,
                                                                                "exportService");
        EycaDataExportViewEntity faultyEntity = mock(EycaDataExportViewEntity.class);
        when(faultyEntity.getDiscountId()).thenThrow(new RuntimeException("Test exception"));

        List<EycaDataExportViewEntity> list = List.of(faultyEntity);

        ByteArrayResource result = expService.buildEycaCsv(list);

        assertNotNull(result);
        assertEquals(0, result.contentLength());
    }

    @Test
    void testSyncOnEyca_AddItemsToDeleteOnCCDB_ok() {
        doNothing().when(eycaExportServiceMock).authenticateOnEyca();
        when(eycaExportServiceMock.searchDiscount(any(), any(), any(Boolean.class)))
               .thenReturn(TestUtils.getSearchApiResponseEyca());

        when(eycaExportServiceMock.listDiscounts(any(), any(), any()))
               .thenReturn(TestUtils.getListApiResponseEyca());

        List<EycaDataExportViewEntity> entityList = TestUtils.getEycaDataExportViewEntityListFromCSV();
        exportService.syncEycaUpdateIdOnEyca(entityList);

        assertEquals(ExportService.LIVE_NO,
                     entityList.stream()
                               .filter(d -> TestUtils.FAKE_OID_1.equals(d.getEycaUpdateId()))
                               .findAny()
                               .get()
                               .getLive());
        assertEquals(ExportService.LIVE_NO,
                     entityList.stream()
                               .filter(d -> TestUtils.FAKE_OID_2.equals(d.getEycaUpdateId()))
                               .findAny()
                               .get()
                               .getLive());
    }

    @Test
    void testSearchDiscount_LiveN_false() {
        SearchResponseEyca resp= TestUtils.getSearchApiResponseEyca();
        resp.getApiResponse().getData().getDiscounts().getData().get(0).setLive(DiscountItemEyca.LiveEnum.NUMBER_1);

        when(eycaApiMock.searchDiscount(any(), any())).thenReturn(resp);

        SearchResponseEyca response= eycaExportService.searchDiscount(TestUtils.createEmptySearchDataExportEyca(),
                                                                          "json",
                                                                          false);

        assertEquals(ExportService.LIVE_YES_INT,
                     response.getApiResponse().getData().getDiscounts().getData().get(0).getLive().getValue());

    }

    @Test
    void testSearchDiscount_LiveN_true() {
        SearchResponseEyca resp= TestUtils.getSearchApiResponseEyca();
        resp.getApiResponse().getData().getDiscounts().getData().get(0).setLive(DiscountItemEyca.LiveEnum.NUMBER_0);

        when(eycaApiMock.searchDiscount(any(), any())).thenReturn(resp);

        SearchResponseEyca response= eycaExportService.searchDiscount(TestUtils.createEmptySearchDataExportEyca(),
                                                                          "json",
                                                                          true);

        assertEquals(ExportService.LIVE_NO_INT,
                     response.getApiResponse().getData().getDiscounts().getData().get(0).getLive().getValue());

    }

   @Test
    void sendDeleteEycaDiscountsWithNADate_KO() {
        initMockitoPreconditions();

        List<EycaDataExportViewEntity> entities = TestUtils.getTobeDeletedEycaDataExportViewEntityList();
        entities.getFirst().setEndDate(null);
        entities.getFirst().setStartDate(null);

        when(eycaDataExportRepository.findAll()).thenReturn(entities);

        DeleteDiscountResponseEyca apiResponseEyca = TestUtils.getDeleteApiResponse();

        when(eycaApiMock.deleteDiscount(any(IdRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        exportService.sendDiscountsToEyca();
        verify(eycaApiMock, times(1)).getApiClient();
    }

    @Test
    void testSendDiscountsToEyca_ExceptionSetsToDeleteFromEycaAdmin() {
        initMockitoPreconditions();

        List<EycaDataExportViewEntity> entities = TestUtils.getTobeDeletedEycaDataExportViewEntityList();
        List<DataExportEycaWrapper<IdRequestEyca>> wrappers = exportService.getWrappersToDeleteOnEyca(entities);

        when(eycaDataExportRepository.findAll())
               .thenReturn(TestUtils.getTobeDeletedEycaDataExportViewEntityList());

        when(exportServiceMock.getWrappersToDeleteOnEyca(any())).thenReturn(wrappers);

        when(eycaExportServiceMock.deleteDiscount(any(), any()))
               .thenThrow(new RestClientException(HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase()));

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(2)).deleteDiscount(any(), any());
        String serverError = HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase();
        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_DELETE,
                                                                        6L,
                                                                        "vendor_0",
                                                                        null,
                                                                        serverError),
                                 new ExportService.EycaRejectionRowView(ExportService.OPERATION_DELETE,
                                                                        8L,
                                                                        "vendor_0",
                                                                        null,
                                                                        serverError)));
    }

    @Test
    void testSendDiscountsToEyca_createItemViewToDeleteFromEycaAdmin() {
        initMockitoPreconditions();

        List<EycaDataExportViewEntity> entities = TestUtils.getTobeDeletedEycaDataExportViewEntityList();
        List<DataExportEycaWrapper<IdRequestEyca>> wrappers = exportService.getWrappersToDeleteOnEyca(entities);

        when(eycaDataExportRepository.findAll())
               .thenReturn(new ArrayList<>(TestUtils.getTobeDeletedEycaDataExportViewEntityList()));

        when(exportServiceMock.getWrappersToDeleteOnEyca(any())).thenReturn(wrappers);

        when(eycaExportServiceMock.listDiscounts(any(), any(), any()))
               .thenReturn(TestUtils.getListApiResponseEyca());

        when(eycaExportServiceMock.deleteDiscount(any(), any()))
               .thenThrow(new RestClientException(HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase()));

        exportService.sendDiscountsToEyca();
        verify(eycaExportServiceMock, times(4)).deleteDiscount(any(), any());
        verify(emailNotificationFacade).notifyAdminForJobEyca(
                anyList(),
                anyInt(),
                anyInt(),
                anyInt(),
                argThat(rejections -> rejections.size() == 4 &&
                                      rejections.stream()
                                                .allMatch(row -> ExportService.OPERATION_DELETE.equals(row.operation()) &&
                                                                 HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase()
                                                                                                 .equals(row.text()))),
                anyList());
    }

    @Test
    void sendDiscountsToEyca_shouldUpdateDiscount_whenEycaEmailUpdateRequiredIsTrue() {
        initMockitoPreconditions();
        ExportService exportServiceSpy = spy(exportService);


        DiscountEntity disc = TestUtils.createSampleDiscountEntity(agreement);
        disc.setVisibleOnEyca(true);
        disc.setEycaUpdateId("EYCA123");
        disc.setEycaEmailUpdateRequired(true);
        disc.setState(DiscountStateEnum.PUBLISHED);
        disc.setStartDate(LocalDate.now());
        disc.setEndDate(LocalDate.now().plusDays(10));
        disc.setEycaLandingPageUrl("xxx");
        disc.setVisibleOnEyca(true);

        doNothing().when(exportServiceSpy).syncEycaUpdateIdOnEyca(anyList());

        when(discountRepository.findByEycaUpdateId(any())).thenReturn(Optional.of(disc));


        EycaDataExportViewEntity viewEntity = new EycaDataExportViewEntity();
        viewEntity.setEycaUpdateId(disc.getEycaUpdateId());
        viewEntity.setLive(ExportService.LIVE_YES);
        viewEntity.setStartDate(LocalDate.now());
        viewEntity.setEndDate(LocalDate.now().plusDays(10));
        viewEntity.setEycaEmailUpdateRequired(true);
        viewEntity.setDiscountType(DiscountCodeTypeEnum.LANDINGPAGE.getEycaDataCode());

        // simulate that only update list contains data
        when(eycaDataExportRepository.findAll()).thenReturn(List.of(viewEntity));

        exportServiceSpy.sendDiscountsToEyca();

        Optional<DiscountEntity> optDisc = discountRepository.findByEycaUpdateId("EYCA123");
        Assertions.assertTrue(optDisc.filter(discountEntity -> !discountEntity.getEycaEmailUpdateRequired())
                                     .isPresent());
    }


    @Test
    void testSendEmailToEyca() {
        initMockitoPreconditions();

        exportService.sendDiscountsToEyca();

        verify(eycaApiMock, times(1)).getApiClient();
    }

    @Test
    void shouldExecuteJobAndCallExportService() {
        // Arrange
        ExportService mockExportService = mock(ExportService.class);
        JobExecutionContext mockContext = mock(JobExecutionContext.class);
        SendDiscountsToEycaJob job = new SendDiscountsToEycaJob(mockExportService);

        // Act
        job.execute(mockContext);

        // Assert
        verify(mockExportService, times(1)).sendDiscountsToEyca();
    }

    @Test
    void sendUpdateEycaDiscountsWithImageSourceWeb_OK() {
        initMockitoPreconditions();

        EycaDataExportViewEntity entity = new EycaDataExportViewEntity();
        entity.setId(1L);
        entity.setDiscountId(1L);
        entity.setEycaUpdateId("test-update-id-001");
        entity.setVendor("Test Vendor");
        entity.setName("Test Discount");
        entity.setImage("https://www.example.com/image.jpg");
        entity.setLive("Y");
        entity.setStartDate(LocalDate.of(2026, Month.JANUARY, 1));
        entity.setEndDate(LocalDate.of(2026, Month.DECEMBER, 31));

        when(eycaDataExportRepository.findAll()).thenReturn(List.of(entity));

        DiscountResponseEyca apiResponseEyca =TestUtils.getApiResponse();
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(apiResponseEyca);

        SearchResponseEyca searchApiResponseEyca = TestUtils.getSearchApiResponseEyca();
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class),
                                                          anyString(),
                                                          any(Boolean.class)))
               .thenReturn(searchApiResponseEyca);

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(1)).updateDiscount(
                argThat(updateData -> updateData.getImageSourceWeb() != null &&
                                                   updateData.getImageSourceWeb().equals("https://www.example.com/image.jpg")),
                anyString()
        );
    }

    @Test
    void setCategoriesOnEyca_setsCodesOnlyOnMatchingRows() {
        DiscountItemEyca withCategories = discountItemOnEyca("eyca-1", "HB", "SP", null);
        DiscountItemEyca withoutId = discountItemOnEyca(null, "LR");
        DiscountItemEyca withoutCategories = new DiscountItemEyca();
        withoutCategories.setId("eyca-3");
        withoutCategories.setCategories(null);

        EycaDataExportViewEntity matchingRow = new EycaDataExportViewEntity();
        matchingRow.setEycaUpdateId("eyca-1");
        EycaDataExportViewEntity rowWithoutCategoriesOnEyca = new EycaDataExportViewEntity();
        rowWithoutCategoriesOnEyca.setEycaUpdateId("eyca-3");
        EycaDataExportViewEntity rowNotOnEyca = new EycaDataExportViewEntity();
        rowNotOnEyca.setEycaUpdateId("other");

        exportService.setCategoriesOnEyca(List.of(matchingRow, rowWithoutCategoriesOnEyca, rowNotOnEyca),
                                          List.of(withCategories, withoutId, withoutCategories));

        assertEquals(List.of("HB", "SP"), matchingRow.getEycaCategories());
        assertNull(rowWithoutCategoriesOnEyca.getEycaCategories());
        assertNull(rowNotOnEyca.getEycaCategories());
    }

    @Test
    void listAllDiscountsOnEyca_readsEveryPageUntilAShorterOne() {
        when(eycaExportServiceMock.listDiscounts(1, ExportService.EYCA_LIST_PAGE_SIZE, ExportService.JSON))
               .thenReturn(listResponseWith(fullListPage("page1-")));
        when(eycaExportServiceMock.listDiscounts(2, ExportService.EYCA_LIST_PAGE_SIZE, ExportService.JSON))
               .thenReturn(listResponseWith(discountItemOnEyca("page2-0", "LR")));

        List<DiscountItemEyca> items = exportService.listAllDiscountsOnEyca();

        assertEquals(ExportService.EYCA_LIST_PAGE_SIZE + 1, items.size());
        assertEquals("page2-0", items.getLast().getId());
        verify(eycaExportServiceMock, times(2)).listDiscounts(anyInt(), anyInt(), anyString());
    }

    @Test
    void listAllDiscountsOnEyca_stopsOnAnEmptyPageAfterAFullOne() {
        when(eycaExportServiceMock.listDiscounts(1, ExportService.EYCA_LIST_PAGE_SIZE, ExportService.JSON))
               .thenReturn(listResponseWith(fullListPage("page1-")));
        when(eycaExportServiceMock.listDiscounts(2, ExportService.EYCA_LIST_PAGE_SIZE, ExportService.JSON))
               .thenReturn(new DiscountResponseEyca());

        List<DiscountItemEyca> items = exportService.listAllDiscountsOnEyca();

        assertEquals(ExportService.EYCA_LIST_PAGE_SIZE, items.size());
        verify(eycaExportServiceMock, times(2)).listDiscounts(anyInt(), anyInt(), anyString());
    }

    @Test
    void listAllDiscountsOnEyca_stopsAtTheSafetyLimit() {
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(listResponseWith(fullListPage("page-")));

        List<DiscountItemEyca> items = exportService.listAllDiscountsOnEyca();

        assertEquals(ExportService.EYCA_LIST_MAX_PAGES * ExportService.EYCA_LIST_PAGE_SIZE, items.size());
        verify(eycaExportServiceMock, times(ExportService.EYCA_LIST_MAX_PAGES))
               .listDiscounts(anyInt(), anyInt(), anyString());
    }

    @Test
    void skipOversizedImages_keepsImagesUpToOneMegabyte() {
        EycaDataExportViewEntity row = rowWithImage(1L, "https://cdn/limit.jpg");
        when(imageSizeReader.contentLength("https://cdn/limit.jpg"))
               .thenReturn(OptionalLong.of(ExportService.EYCA_IMAGE_MAX_BYTES));

        List<ExportService.EycaSkippedImageRowView> skipped = exportService.skipOversizedImages(List.of(row));

        assertTrue(skipped.isEmpty());
        assertEquals("https://cdn/limit.jpg", row.getImage());
    }

    @Test
    void skipOversizedImages_removesImagesOverOneMegabyte() {
        EycaDataExportViewEntity row = rowWithImage(1L, "https://cdn/large.jpg");
        when(imageSizeReader.contentLength("https://cdn/large.jpg")).thenReturn(OptionalLong.of(2_097_152L));

        List<ExportService.EycaSkippedImageRowView> skipped = exportService.skipOversizedImages(List.of(row));

        assertEquals(List.of(new ExportService.EycaSkippedImageRowView(1L,
                                                                       "Test Vendor",
                                                                       "Immagine di 2,0 MB, oltre il limite di 1 MB")),
                     skipped);
        assertNull(row.getImage());
    }

    @Test
    void skipOversizedImages_removesImagesWithoutSize() {
        EycaDataExportViewEntity row = rowWithImage(1L, "https://cdn/nolength.jpg");
        when(imageSizeReader.contentLength("https://cdn/nolength.jpg")).thenReturn(OptionalLong.empty());

        List<ExportService.EycaSkippedImageRowView> skipped = exportService.skipOversizedImages(List.of(row));

        assertEquals(List.of(new ExportService.EycaSkippedImageRowView(1L,
                                                                       "Test Vendor",
                                                                       ExportService.IMAGE_SIZE_NOT_AVAILABLE)),
                     skipped);
        assertNull(row.getImage());
    }

    @Test
    void skipOversizedImages_readsEachImageOnceAndOnlyForRowsToSend() {
        EycaDataExportViewEntity first = rowWithImage(1L, "https://cdn/shared.jpg");
        EycaDataExportViewEntity second = rowWithImage(2L, "https://cdn/shared.jpg");
        EycaDataExportViewEntity toDelete = rowWithImage(3L, "https://cdn/deleted.jpg");
        toDelete.setLive(ExportService.LIVE_NO);
        EycaDataExportViewEntity withoutImage = rowWithImage(4L, null);
        EycaDataExportViewEntity blankImage = rowWithImage(5L, " ");

        List<ExportService.EycaSkippedImageRowView> skipped =
                exportService.skipOversizedImages(List.of(first, second, toDelete, withoutImage, blankImage));

        assertTrue(skipped.isEmpty());
        verify(imageSizeReader, times(1)).contentLength("https://cdn/shared.jpg");
        verify(imageSizeReader, times(1)).contentLength(anyString());
        assertEquals("https://cdn/deleted.jpg", toDelete.getImage());
    }

    @Test
    void sendDiscountsToEyca_reportsImagesNotSentInTheSummary() {
        initMockitoPreconditions();
        EycaDataExportViewEntity entity = updatableEntity(1L, "test-update-id-001", "HB");
        entity.setImage("https://cdn/large.jpg");
        when(eycaDataExportRepository.findAll()).thenReturn(new ArrayList<>(List.of(entity)));
        when(imageSizeReader.contentLength("https://cdn/large.jpg")).thenReturn(OptionalLong.of(2_097_152L));
        when(discountRepository.findByEycaUpdateId("test-update-id-001"))
               .thenReturn(Optional.of(TestUtils.createSampleDiscountEntity(agreement)));
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(TestUtils.getListApiResponseEycaEmpty());
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), any(Boolean.class)))
               .thenReturn(TestUtils.getSearchApiResponseEyca());
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(TestUtils.getApiResponse());

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock).updateDiscount(argThat(update -> update.getImageSourceWeb() == null),
                                                     anyString());
        verify(emailNotificationFacade).notifyAdminForJobEyca(
                anyList(),
                anyInt(),
                anyInt(),
                anyInt(),
                anyList(),
                argThat(images -> images.equals(List.of(new ExportService.EycaSkippedImageRowView(
                        1L,
                        "Test Vendor",
                        "Immagine di 2,0 MB, oltre il limite di 1 MB")))));
    }

    private EycaDataExportViewEntity rowWithImage(Long id, String image) {
        EycaDataExportViewEntity row = updatableEntity(id, "eyca-" + id, "HB");
        row.setImage(image);
        return row;
    }

    @Test
    void syncEycaUpdateIdOnEyca_usesTheSecondPageForCategoriesAndOrphans() {
        when(eycaExportServiceMock.listDiscounts(1, ExportService.EYCA_LIST_PAGE_SIZE, ExportService.JSON))
               .thenReturn(listResponseWith(fullListPage("page1-")));
        List<DiscountItemEyca> secondPage = List.of(discountItemOnEyca("page2-known", "HB", "SP"),
                                                    discountItemOnEyca("page2-orphan", "LR"));
        when(eycaExportServiceMock.listDiscounts(2, ExportService.EYCA_LIST_PAGE_SIZE, ExportService.JSON))
               .thenReturn(listResponseWith(secondPage));
        when(discountRepository.findByEycaUpdateId(anyString()))
               .thenReturn(Optional.of(TestUtils.createSampleDiscountEntity(agreement)));
        when(discountRepository.findByEycaUpdateId("page2-orphan")).thenReturn(Optional.empty());
        EycaDataExportViewEntity rowOnSecondPage = updatableEntity(1L, "page2-known", "HB");
        rowOnSecondPage.setLive(ExportService.LIVE_NO);
        List<EycaDataExportViewEntity> exportViewEntities = new ArrayList<>(List.of(rowOnSecondPage));

        exportService.syncEycaUpdateIdOnEyca(exportViewEntities);

        assertEquals(List.of("HB", "SP"), rowOnSecondPage.getEycaCategories());
        assertEquals(2, exportViewEntities.size());
        EycaDataExportViewEntity orphan = exportViewEntities.getLast();
        assertEquals("page2-orphan", orphan.getEycaUpdateId());
        assertEquals(ExportService.LIVE_NO, orphan.getLive());
    }

    @Test
    void sendUpdateEycaDiscounts_CategoriesOnEyca_SendsAddedAndRemovedCodes() {
        initMockitoPreconditions();

        EycaDataExportViewEntity entity = updatableEntity(1L, "test-update-id-001", "HB,HE");
        when(eycaDataExportRepository.findAll()).thenReturn(new ArrayList<>(List.of(entity)));
        when(discountRepository.findByEycaUpdateId("test-update-id-001"))
               .thenReturn(Optional.of(TestUtils.createSampleDiscountEntity(agreement)));
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(listResponseWith(discountItemOnEyca("test-update-id-001", "HB", "SP")));
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), any(Boolean.class)))
               .thenReturn(TestUtils.getSearchApiResponseEyca());
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(TestUtils.getApiResponse());

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(1)).updateDiscount(
                argThat(updateData -> List.of(CategoryCodeEyca.HE).equals(updateData.getPlusCategories()) &&
                                      List.of(CategoryCodeEyca.SP).equals(updateData.getMinusCategories())),
                anyString());
    }

    @Test
    void sendUpdateEycaDiscounts_InvalidCategory_SkipsOnlyThatDiscount() {
        initMockitoPreconditions();

        EycaDataExportViewEntity validEntity = updatableEntity(1L, "test-update-id-001", "SV");
        EycaDataExportViewEntity invalidEntity = updatableEntity(2L, "test-update-id-002", "XX");
        when(eycaDataExportRepository.findAll()).thenReturn(new ArrayList<>(List.of(validEntity, invalidEntity)));
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), any(Boolean.class)))
               .thenReturn(TestUtils.getSearchApiResponseEyca());
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(TestUtils.getApiResponse());

        exportService.sendDiscountsToEyca();

        verify(eycaExportServiceMock, times(1)).updateDiscount(any(UpdateDiscountRequestEyca.class), anyString());
        verify(emailNotificationFacade, never()).notifyAdminForJobEycaFailure(anyString());
    }

    private EycaDataExportViewEntity updatableEntity(Long id, String eycaUpdateId, String categories) {
        EycaDataExportViewEntity entity = new EycaDataExportViewEntity();
        entity.setId(id);
        entity.setDiscountId(id);
        entity.setEycaUpdateId(eycaUpdateId);
        entity.setVendor("Test Vendor");
        entity.setName("Test Discount");
        entity.setCategories(categories);
        entity.setLive("Y");
        entity.setStartDate(LocalDate.of(2026, Month.JANUARY, 1));
        entity.setEndDate(LocalDate.of(2026, Month.DECEMBER, 31));
        return entity;
    }

    private DiscountItemEyca discountItemOnEyca(String id, String... categoryCodes) {
        DiscountItemEyca item = new DiscountItemEyca();
        item.setId(id);
        List<CategoryEyca> categories = new ArrayList<>();
        for (String code : categoryCodes) {
            CategoryEyca category = new CategoryEyca();
            category.setId(code);
            categories.add(category);
        }
        item.setCategories(categories);
        return item;
    }

    private DiscountResponseEyca listResponseWith(DiscountItemEyca item) {
        return listResponseWith(List.of(item));
    }

    private DiscountResponseEyca listResponseWith(List<DiscountItemEyca> items) {
        DiscountResponseEyca response = TestUtils.getListApiResponseEycaEmpty();
        response.getApiResponse().getData().setDiscount(items);
        return response;
    }

    private List<DiscountItemEyca> fullListPage(String idPrefix) {
        List<DiscountItemEyca> items = new ArrayList<>();
        for (int i = 0; i < ExportService.EYCA_LIST_PAGE_SIZE; i++) {
            items.add(discountItemOnEyca(idPrefix + i, "LR"));
        }
        return items;
    }

    @Test
    void sendCreateEycaDiscounts_ErrorInResponse_IsReportedWithEycaCodeAndText() {
        prepareCreate();
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(eycaErrorResponse(103, "brand_description: missing."));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_CREATE,
                                                                        1L,
                                                                        "vendor_0",
                                                                        103,
                                                                        "brand_description: missing.")));
    }

    @Test
    void sendCreateEycaDiscounts_NoDiscountInResponse_IsReported() {
        prepareCreate();
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenReturn(TestUtils.getListApiResponseEycaEmpty());

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_CREATE,
                                                                        1L,
                                                                        "vendor_0",
                                                                        null,
                                                                        ExportService.NO_DISCOUNT_IN_EYCA_RESPONSE)));
    }

    @Test
    void sendCreateEycaDiscounts_BadRequest_IsReportedWithCodeAndTextFromBody() {
        prepareCreate();
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenThrow(badRequest("{\"api_response\":{\"code\":103,\"text\":\"web: missing.\",\"error\":1}}"));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_CREATE,
                                                                        1L,
                                                                        "vendor_0",
                                                                        103,
                                                                        "web: missing.")));
    }

    @Test
    void sendCreateEycaDiscounts_ServerError_IsReportedWithHttpStatus() {
        prepareCreate();
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR,
                                                          "Internal Server Error",
                                                          new HttpHeaders(),
                                                          "not json".getBytes(StandardCharsets.UTF_8),
                                                          StandardCharsets.UTF_8));

        exportService.sendDiscountsToEyca();

        verify(emailNotificationFacade).notifyAdminForJobEyca(anyList(), anyInt(), anyInt(), anyInt(), argThat(
                rejections -> rejections.size() == 1 && rejections.getFirst().code() == null &&
                              rejections.getFirst().text().startsWith("500")), anyList());
    }

    @Test
    void sendCreateEycaDiscounts_ConnectionError_IsReportedWithMessage() {
        prepareCreate();
        when(eycaExportServiceMock.createDiscount(any(CreateDiscountRequestEyca.class), anyString()))
               .thenThrow(new ResourceAccessException("I/O error on POST request"));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_CREATE,
                                                                        1L,
                                                                        "vendor_0",
                                                                        null,
                                                                        "I/O error on POST request")));
    }

    @Test
    void sendUpdateEycaDiscounts_ErrorWithoutText_IsReportedWithDefaultText() {
        prepareUpdate();
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(eycaErrorResponse(5, null));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_UPDATE,
                                                                        1L,
                                                                        "Test Vendor",
                                                                        5,
                                                                        ExportService.EYCA_ERROR_WITHOUT_TEXT)));
    }

    @Test
    void sendUpdateEycaDiscounts_BadRequestWithoutApiResponse_IsReportedWithHttpStatus() {
        prepareUpdate();
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenThrow(badRequest("{}"));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_UPDATE,
                                                                        1L,
                                                                        "Test Vendor",
                                                                        null,
                                                                        "400 BAD_REQUEST Bad Request")));
    }

    @Test
    void sendUpdateEycaDiscounts_CgnException_IsNotReportedAsEycaRejection() {
        prepareUpdate();
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenThrow(new CGNException("internal error"));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of());
        verify(emailNotificationFacade, never()).notifyAdminForJobEycaFailure(anyString());
    }

    @Test
    void sendUpdateEycaDiscounts_Success_ReportsNoRejections() {
        prepareUpdate();
        when(eycaExportServiceMock.updateDiscount(any(UpdateDiscountRequestEyca.class), anyString()))
               .thenReturn(TestUtils.getApiResponse());

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of());
    }

    @Test
    void sendDeleteEycaDiscounts_ErrorInResponse_IsReported() {
        prepareDelete();
        DeleteDiscountResponseApiResponseEyca apiResponse = new DeleteDiscountResponseApiResponseEyca();
        apiResponse.setError(DeleteDiscountResponseApiResponseEyca.ErrorEnum.NUMBER_1);
        apiResponse.setCode(104);
        apiResponse.setText("discount not found");
        DeleteDiscountResponseEyca response = new DeleteDiscountResponseEyca();
        response.setApiResponse(apiResponse);
        when(eycaExportServiceMock.deleteDiscount(any(IdRequestEyca.class), anyString())).thenReturn(response);

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_DELETE,
                                                                        7L,
                                                                        "Test Vendor",
                                                                        104,
                                                                        "discount not found")));
    }

    @Test
    void sendDeleteEycaDiscounts_BadRequest_IsReported() {
        prepareDelete();
        when(eycaExportServiceMock.deleteDiscount(any(IdRequestEyca.class), anyString()))
               .thenThrow(badRequest("{\"api_response\":{\"code\":5,\"text\":\"invalid id\",\"error\":1}}"));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_DELETE,
                                                                        7L,
                                                                        "Test Vendor",
                                                                        5,
                                                                        "invalid id")));
    }

    @Test
    void sendDeleteEycaDiscounts_ServerError_GoesToEycaAdminAndToRejections() {
        prepareDelete();
        when(eycaExportServiceMock.deleteDiscount(any(IdRequestEyca.class), anyString()))
               .thenThrow(HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR,
                                                          "Internal Server Error",
                                                          new HttpHeaders(),
                                                          new byte[0],
                                                          StandardCharsets.UTF_8));

        exportService.sendDiscountsToEyca();

        verifyRejections(List.of(new ExportService.EycaRejectionRowView(ExportService.OPERATION_DELETE,
                                                                        7L,
                                                                        "Test Vendor",
                                                                        null,
                                                                        HttpStatus.INTERNAL_SERVER_ERROR + " Internal Server Error")));
    }

    private void prepareCreate() {
        initMockitoPreconditions();
        DiscountEntity discountEntity = TestUtils.createSampleDiscountEntity(agreement);
        discountEntity.setId(1L);
        when(eycaDataExportRepository.findAll())
               .thenReturn(new ArrayList<>(List.of(TestUtils.getEycaDataExportForCreate().getFirst())));
        when(discountRepository.findById(1L)).thenReturn(Optional.of(discountEntity));
        when(eycaExportServiceMock.listDiscounts(anyInt(), anyInt(), anyString()))
               .thenReturn(TestUtils.getListApiResponseEycaEmpty());
    }

    private void prepareUpdate() {
        initMockitoPreconditions();
        when(eycaDataExportRepository.findAll())
               .thenReturn(new ArrayList<>(List.of(updatableEntity(1L, "test-update-id-001", "SV"))));
        when(eycaExportServiceMock.searchDiscount(any(SearchDiscountRequestEyca.class), anyString(), any(Boolean.class)))
               .thenReturn(TestUtils.getSearchApiResponseEyca());
    }

    private void prepareDelete() {
        initMockitoPreconditions();
        EycaDataExportViewEntity entity = updatableEntity(7L, "test-delete-id-001", "SV");
        entity.setLive("N");
        when(eycaDataExportRepository.findAll()).thenReturn(new ArrayList<>(List.of(entity)));
    }

    private void verifyRejections(List<ExportService.EycaRejectionRowView> expected) {
        verify(emailNotificationFacade).notifyAdminForJobEyca(anyList(),
                                                              anyInt(),
                                                              anyInt(),
                                                              anyInt(),
                                                              argThat(expected::equals),
                                                              anyList());
    }

    private static DiscountResponseEyca eycaErrorResponse(Integer code, String text) {
        DiscountResponseApiResponseEyca apiResponse = new DiscountResponseApiResponseEyca();
        apiResponse.setError(DiscountResponseApiResponseEyca.ErrorEnum.NUMBER_1);
        apiResponse.setCode(code);
        apiResponse.setText(text);
        DiscountResponseEyca response = new DiscountResponseEyca();
        response.setApiResponse(apiResponse);
        return response;
    }

    private static HttpClientErrorException badRequest(String body) {
        return HttpClientErrorException.create(HttpStatus.BAD_REQUEST,
                                               "Bad Request",
                                               new HttpHeaders(),
                                               body.getBytes(StandardCharsets.UTF_8),
                                               StandardCharsets.UTF_8);
    }
}