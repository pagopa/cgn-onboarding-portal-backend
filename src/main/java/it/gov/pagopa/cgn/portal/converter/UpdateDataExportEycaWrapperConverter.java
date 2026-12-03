package it.gov.pagopa.cgn.portal.converter;


import it.gov.pagopa.cgn.portal.converter.referent.DataExportEycaWrapper;
import it.gov.pagopa.cgn.portal.model.EycaDataExportViewEntity;
import it.gov.pagopa.cgnonboardingportal.eycadataexport.model.CategoryCodeEyca;
import it.gov.pagopa.cgnonboardingportal.eycadataexport.model.UpdateDiscountRequestEyca;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.NotImplementedException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

@Slf4j
@Service
public class UpdateDataExportEycaWrapperConverter
        extends AbstractConverter<EycaDataExportViewEntity, DataExportEycaWrapper<UpdateDiscountRequestEyca>> {

    @Override
    protected Function<EycaDataExportViewEntity, DataExportEycaWrapper<UpdateDiscountRequestEyca>> toDtoFunction() {
        return toDto;
    }

    @Override
    protected Function<DataExportEycaWrapper<UpdateDiscountRequestEyca>, EycaDataExportViewEntity> toEntityFunction() {
        throw new NotImplementedException();
    }

    protected Function<EycaDataExportViewEntity, DataExportEycaWrapper<UpdateDiscountRequestEyca>> toDto = entity -> {


        UpdateDiscountRequestEyca updateDataExportEyca = new UpdateDiscountRequestEyca();
        updateDataExportEyca.setId(entity.getEycaUpdateId());
        updateDataExportEyca.setEmail(entity.getEmail());
        updateDataExportEyca.setName(entity.getName());
        updateDataExportEyca.setPhone(entity.getPhone());
        updateDataExportEyca.setNameLocal(entity.getNameLocal());
        updateDataExportEyca.setVendor(entity.getVendor());
        updateDataExportEyca.setWeb(entity.getWeb());
        updateDataExportEyca.setText(entity.getText());
        updateDataExportEyca.setTextLocal(entity.getTextLocal());
        updateDataExportEyca.setTermsAndConditions(entity.getTermsAndConditions());
        updateDataExportEyca.setTermsAndConditionsLocal(entity.getTermsAndConditionsLocal());
        updateDataExportEyca.setInstructions(entity.getInstructions());
        updateDataExportEyca.setInstructionsLocal(entity.getInstructionsLocal());
        updateDataExportEyca.setBrandDescription(entity.getBrandDescription());
        updateDataExportEyca.setBrandDescriptionLocal(entity.getBrandDescriptionLocal());
        updateDataExportEyca.setExpiryDate(entity.getEndDate());
        updateDataExportEyca.setImageSourceWeb(entity.getImage());
        if (!StringUtils.isEmpty(entity.getCategories())) {
            List<String> wantedCategories = Arrays.asList(entity.getCategories().split(","));
            List<String> categoriesOnEyca = Optional.ofNullable(entity.getEycaCategories()).orElse(List.of());
            updateDataExportEyca.setPlusCategories(wantedCategories.stream()
                                                                   .filter(code -> !categoriesOnEyca.contains(code))
                                                                   .sorted()
                                                                   .map(CategoryCodeEyca::fromValue)
                                                                   .toList());
            updateDataExportEyca.setMinusCategories(categoriesOnEyca.stream()
                                                                    .filter(code -> !wantedCategories.contains(code))
                                                                    .filter(code -> isKnownCategory(code,
                                                                                                    entity.getDiscountId()))
                                                                    .sorted()
                                                                    .map(CategoryCodeEyca::fromValue)
                                                                    .toList());
        }

        DataExportEycaWrapper<UpdateDiscountRequestEyca> dto = new DataExportEycaWrapper<>(
                updateDataExportEyca);
        dto.setEycaUpdateId(entity.getEycaUpdateId());
        dto.setDiscountID(entity.getDiscountId());
        dto.setDiscountType(entity.getDiscountType());
        dto.setVendor(entity.getVendor());
        dto.setStartDate(entity.getStartDate().format(DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ITALIAN)));
        dto.setEndDate(entity.getEndDate().format(DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ITALIAN)));
        dto.setLimitOfUse("No Limit");

        dto.setStaticCode(entity.getStaticCode());
        dto.setEycaLandingPageUrl(entity.getEycaLandingPageUrl());
        dto.setEycaEmailUpdateRequired(entity.getEycaEmailUpdateRequired());
        dto.setCcdbId(entity.getCcdbId());
        return dto;
    };

    private static boolean isKnownCategory(String code, Long discountId) {
        boolean known = Arrays.stream(CategoryCodeEyca.values()).anyMatch(category -> category.getValue().equals(code));
        if (!known) {
            log.warn("UPDATE discountId {}: category {} on EYCA is not a known code, it is not removed", discountId, code);
        }
        return known;
    }
}
