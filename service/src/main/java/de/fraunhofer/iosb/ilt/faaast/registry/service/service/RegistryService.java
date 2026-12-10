/*
 * Copyright (c) 2021 Fraunhofer IOSB, eine rechtlich nicht selbstaendige
 * Einrichtung der Fraunhofer-Gesellschaft zur Foerderung der angewandten
 * Forschung e.V.
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * http://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package de.fraunhofer.iosb.ilt.faaast.registry.service.service;

import de.fraunhofer.iosb.ilt.faaast.registry.core.AasRepository;
import de.fraunhofer.iosb.ilt.faaast.registry.core.exception.*;
import de.fraunhofer.iosb.ilt.faaast.registry.core.model.AssetLink;
import de.fraunhofer.iosb.ilt.faaast.registry.core.query.json.Query;
import de.fraunhofer.iosb.ilt.faaast.registry.service.helper.ConstraintHelper;
import de.fraunhofer.iosb.ilt.faaast.service.model.api.paging.Page;
import de.fraunhofer.iosb.ilt.faaast.service.model.api.paging.PagingInfo;
import de.fraunhofer.iosb.ilt.faaast.service.util.EncodingHelper;
import de.fraunhofer.iosb.ilt.faaast.service.util.Ensure;
import java.util.List;
import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShellDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.AssetKind;
import org.eclipse.digitaltwin.aas4j.v3.model.OperationResult;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;


/**
 * The service for the registry.
 */
@Service
public class RegistryService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RegistryService.class);
    public static final String AAS_NOT_NULL_TXT = "aas must be non-null";
    public static final String SPECIFIC_ASSET_IDS_NOT_NULL_TXT = "specificAssetIds must be non-null";
    public static final String SUBMODEL_NOT_NULL_TXT = "submodel must be non-null";

    private final AasRepository aasRepository;
    private final TransactionService transactionService;

    @Autowired
    public RegistryService(AasRepository aasRepository, TransactionService transactionService) {
        this.aasRepository = aasRepository;
        this.transactionService = transactionService;
    }


    /**
     * Retrieves a list of all registered Asset Administration Shells.
     *
     * @param assetType The desired Asset Type.
     * @param assetKind The desired Asset Kind.
     * @param paging The paging information.
     * @return The list of all registered Asset Administration Shells.
     */
    public Page<AssetAdministrationShellDescriptor> getAASs(String assetType, AssetKind assetKind, PagingInfo paging) {
        // Asset type is Base64URL encoded
        String assetTypeDecoded = EncodingHelper.base64UrlDecode(assetType);
        if ((assetTypeDecoded != null) && (assetTypeDecoded.length() > ConstraintHelper.MAX_IDENTIFIER_LENGTH)) {
            throw new BadRequestException("AssetType too long");
        }
        if (assetType != null) {
            LOGGER.atDebug().log("getAASs: AssetType {}", assetType.replaceAll("[\n\r]", "_"));
        }
        if (assetKind != null) {
            LOGGER.debug("getAASs: AssetKind {}", assetKind);
        }
        return aasRepository.getAASs(assetTypeDecoded, assetKind, paging);
    }


    /**
     * Retrieves the Asset Administration Shell with the given ID.
     *
     * @param id The ID of the desired Asset Administration Shell.
     * @return The desired Asset Administration Shell.
     * @throws ResourceNotFoundException When the AAS was not found.
     */
    public AssetAdministrationShellDescriptor getAAS(String id) throws ResourceNotFoundException {
        return aasRepository.getAAS(EncodingHelper.base64UrlDecode(id));
    }


    /**
     * Retrieves the Asset Administration Shell IDs with the given AssetLink.
     *
     * @param assetLinks The AssetLinks of the desired Asset Administration Shells.
     * @param paging The paging information.
     * @return The desired Asset Administration Shell IDs.
     */
    public Page<String> getAASIdsByAssetLink(List<AssetLink> assetLinks, PagingInfo paging) {
        Ensure.requireNonNull(assetLinks, SPECIFIC_ASSET_IDS_NOT_NULL_TXT);

        return aasRepository.getAASIdentifiersByAssetLink(assetLinks, paging);
    }


    /**
     * Create the given Asset Administration Shell.
     *
     * @param aas The desired Asset Administration Shell.
     * @return The created Asset Administration Shell.
     * @throws ResourceAlreadyExistsException When the AAS already exists.
     */
    public AssetAdministrationShellDescriptor createAAS(AssetAdministrationShellDescriptor aas) throws ResourceAlreadyExistsException {
        ConstraintHelper.validate(aas);
        LOGGER.debug("createAAS: {}; Thread: {}", aas.getId(), Thread.currentThread().getId());
        if (aas.getSubmodelDescriptors() != null) {
            aas.getSubmodelDescriptors().stream().forEach(this::checkSubmodelIdentifiers);
        }
        int nr = aasRepository.startTransaction();
        try {
            AssetAdministrationShellDescriptor retval = aasRepository.create(aas);
            aasRepository.commitTransaction(nr);
            return retval;
        }
        catch (Exception ex) {
            aasRepository.rollbackTransaction(nr);
            throw ex;
        }
    }


    /**
     * Deletes the Asset Administration Shell with the given ID.
     *
     * @param id The ID of the desired Asset Administration Shell.
     * @throws ResourceNotFoundException When the AAS was not found.
     */
    public void deleteAAS(String id) throws ResourceNotFoundException {
        String idDecoded = EncodingHelper.base64UrlDecode(id);
        LOGGER.debug("deleteAAS: AAS {}", idDecoded);
        int nr = aasRepository.startTransaction();
        try {
            aasRepository.deleteAAS(idDecoded);
            aasRepository.commitTransaction(nr);
        }
        catch (Exception ex) {
            aasRepository.rollbackTransaction(nr);
            throw ex;
        }
    }


    /**
     * Updates the given Asset Administration Shell.
     *
     * @param id The ID of the desired Asset Administration Shell.
     * @param aas The desired Asset Administration Shell.
     * @return The Asset Administration Shell if it was created, null if it was updated..
     * @throws ResourceNotFoundException When the AAS was not found.
     */
    public AssetAdministrationShellDescriptor updateAAS(String id, AssetAdministrationShellDescriptor aas) throws ResourceNotFoundException {
        Ensure.requireNonNull(aas, AAS_NOT_NULL_TXT);
        String idDecoded = EncodingHelper.base64UrlDecode(id);
        LOGGER.debug("updateAAS: {}", idDecoded);
        checkShellIdentifiers(aas);
        aas.getSubmodelDescriptors().stream().forEach(this::checkSubmodelIdentifiers);
        int nr = aasRepository.startTransaction();
        try {
            AssetAdministrationShellDescriptor retval = aasRepository.update(idDecoded, aas);
            aasRepository.commitTransaction(nr);
            return retval;
        }
        catch (Exception ex) {
            aasRepository.rollbackTransaction(nr);
            throw ex;
        }
    }


    /**
     * Retrieves a list of all registered Submodels.
     *
     * @param paging The paging information.
     * @return The list of Submodels.
     * @throws ResourceNotFoundException When the AAS was not found.
     */
    public Page<SubmodelDescriptor> getSubmodels(PagingInfo paging) throws ResourceNotFoundException {
        return getSubmodels(null, paging);
    }


    /**
     * Retrieves a list of all Submodels of the given Asset Administration Shell.
     *
     * @param aasId The ID of the desired Asset Administration Shell.
     * @param paging The paging information.
     * @return The list of Submodels.
     * @throws ResourceNotFoundException When the AAS was not found.
     */
    public Page<SubmodelDescriptor> getSubmodels(String aasId, PagingInfo paging) throws ResourceNotFoundException {
        Page<SubmodelDescriptor> retval;
        if (aasId == null) {
            retval = aasRepository.getSubmodels(paging);
        }
        else {
            String aasIdDecoded = EncodingHelper.base64UrlDecode(aasId);
            retval = aasRepository.getSubmodels(aasIdDecoded, paging);
        }
        return retval;
    }


    /**
     * Retrieves the Submodel with given Submodel ID.
     *
     * @param submodelId The ID of the desired Submodel.
     * @return The desired Submodel.
     * @throws ResourceNotFoundException When the Submodel was not found.
     */
    public SubmodelDescriptor getSubmodel(String submodelId) throws ResourceNotFoundException {
        return getSubmodel(null, submodelId);
    }


    /**
     * Retrieves the Submodel with given AAS ID and Submodel ID.
     *
     * @param aasId The ID of the desired Asset Administration Shell.
     * @param submodelId The ID of the desired Submodel.
     * @return The desired Submodel.
     * @throws ResourceNotFoundException When the AAS or Submodel was not found.
     */
    public SubmodelDescriptor getSubmodel(String aasId, String submodelId) throws ResourceNotFoundException {
        String submodelIdDecoded = EncodingHelper.base64UrlDecode(submodelId);
        if (aasId == null) {
            return aasRepository.getSubmodel(submodelIdDecoded);
        }
        else {
            String aasIdDecoded = EncodingHelper.base64UrlDecode(aasId);
            return aasRepository.getSubmodel(aasIdDecoded, submodelIdDecoded);
        }
    }


    /**
     * Creates a new submodel.
     *
     * @param submodel The desired submodel.
     * @return The created submodel.
     * @throws ResourceNotFoundException When the AAS was not found.
     * @throws ResourceAlreadyExistsException When the Submodel already exists.
     */
    public SubmodelDescriptor createSubmodel(SubmodelDescriptor submodel) throws ResourceNotFoundException, ResourceAlreadyExistsException {
        return createSubmodel(null, submodel);
    }


    /**
     * Create a new Submodel in the given AAS.
     *
     * @param aasId The ID of the desired AAS.
     * @param submodel The submodel to add.
     * @return The descriptor of the created submodel.
     * @throws ResourceNotFoundException When the AAS was not found.
     * @throws ResourceAlreadyExistsException When the Submodel already exists.
     */
    public SubmodelDescriptor createSubmodel(String aasId, SubmodelDescriptor submodel) throws ResourceNotFoundException, ResourceAlreadyExistsException {
        ConstraintHelper.validate(submodel);
        int nr = aasRepository.startTransaction();
        try {
            SubmodelDescriptor retval;
            if (aasId == null) {
                LOGGER.debug("createSubmodel: Submodel {}", submodel.getId());
                retval = aasRepository.addSubmodel(submodel);
            }
            else {
                String aasIdDecoded = EncodingHelper.base64UrlDecode(aasId);
                LOGGER.debug("createSubmodel: AAS '{}'; Submodel {}", aasIdDecoded, submodel.getId());
                retval = aasRepository.addSubmodel(aasIdDecoded, submodel);
            }
            aasRepository.commitTransaction(nr);
            return retval;
        }
        catch (Exception ex) {
            aasRepository.rollbackTransaction(nr);
            throw ex;
        }
    }


    /**
     * Deletes the Submodel with the given ID.
     *
     * @param submodelId The ID of the desired Submodel.
     * @throws ResourceNotFoundException When the Submodel was not found.
     */
    public void deleteSubmodel(String submodelId) throws ResourceNotFoundException {
        deleteSubmodel(null, submodelId);
    }


    /**
     * Deletes the Submodel with the given AAS ID and Submodel ID.
     *
     * @param aasId The ID of the desired AAS.
     * @param submodelId The ID of the desired Submodel.
     * @throws ResourceNotFoundException When the Submodel was not found.
     */
    public void deleteSubmodel(String aasId, String submodelId) throws ResourceNotFoundException {
        String submodelIdDecoded = EncodingHelper.base64UrlDecode(submodelId);
        int nr = aasRepository.startTransaction();
        try {
            if (aasId == null) {
                LOGGER.debug("deleteSubmodel: Submodel {}", submodelIdDecoded);
                aasRepository.deleteSubmodel(submodelIdDecoded);
            }
            else {
                String aasIdDecoded = EncodingHelper.base64UrlDecode(aasId);
                LOGGER.debug("deleteSubmodel: AAS '{}'; Submodel {}", aasIdDecoded, submodelIdDecoded);
                aasRepository.deleteSubmodel(aasIdDecoded, submodelIdDecoded);
            }
            aasRepository.commitTransaction(nr);
        }
        catch (Exception ex) {
            aasRepository.rollbackTransaction(nr);
            throw ex;
        }
    }


    /**
     * Updates the given Submodel.
     *
     * @param submodelId The ID of the desired Submodel.
     * @param submodel The desired Submodel.
     * @return The Submodel if it was created, null if it was updated.
     * @throws ResourceNotFoundException When the Submodel was not found.
     */
    public SubmodelDescriptor updateSubmodel(String submodelId, SubmodelDescriptor submodel) throws ResourceNotFoundException {
        Ensure.requireNonNull(submodel, SUBMODEL_NOT_NULL_TXT);
        String submodelIdDecoded = EncodingHelper.base64UrlDecode(submodelId);
        checkSubmodelIdentifiers(submodel);
        LOGGER.debug("updateSubmodel: Submodel {}", submodelIdDecoded);
        int nr = aasRepository.startTransaction();
        try {
            SubmodelDescriptor retval = aasRepository.updateSubmodel(submodelIdDecoded, submodel);
            aasRepository.commitTransaction(nr);
            return retval;
        }
        catch (Exception ex) {
            aasRepository.rollbackTransaction(nr);
            throw ex;
        }
    }


    /**
     * Updates the given Submodel.
     *
     * @param aasId The ID of the desired AAS.
     * @param submodelId The ID of the desired Submodel.
     * @param submodel The desired Submodel.
     * @return The Submodel if it was created, null if it was updated.
     * @throws ResourceNotFoundException When the AAS was not found.
     */
    public SubmodelDescriptor updateSubmodel(String aasId, String submodelId, SubmodelDescriptor submodel) throws ResourceNotFoundException {
        Ensure.requireNonNull(submodel, SUBMODEL_NOT_NULL_TXT);
        String aasIdDecoded = EncodingHelper.base64UrlDecode(aasId);
        String submodelIdDecoded = EncodingHelper.base64UrlDecode(submodelId);
        checkSubmodelIdentifiers(submodel);
        LOGGER.debug("updateSubmodel: AAS '{}'; Submodel {}", aasIdDecoded, submodelIdDecoded);
        int nr = aasRepository.startTransaction();
        try {
            SubmodelDescriptor retval = aasRepository.updateSubmodel(aasIdDecoded, submodelIdDecoded, submodel);
            aasRepository.commitTransaction(nr);
            return retval;
        }
        catch (Exception ex) {
            aasRepository.rollbackTransaction(nr);
            throw ex;
        }
    }


    /**
     * Queries for specific AASs.
     *
     * @param query The desired query.
     * @param paging The paging information.
     * @return The list of matching Asset Administration Shells.
     */
    public Page<AssetAdministrationShellDescriptor> queryAASs(Query query, PagingInfo paging) {
        Ensure.requireNonNull(query);
        LOGGER.debug("queryAASs: {}", query);
        return aasRepository.queryAASs(query, paging);
    }


    /**
     * Queries for specific Submodels.
     *
     * @param query The desired query.
     * @param paging The paging information.
     * @return The list of matching Submodels.
     */
    public Page<SubmodelDescriptor> querySubmodels(Query query, PagingInfo paging) {
        Ensure.requireNonNull(query);
        LOGGER.debug("querySubmodels: {}", query);
        return aasRepository.querySubmodels(query, paging);
    }


    /**
     * Bulk operation for creating multiple submodel descriptors.
     *
     * @param submodels The desired submodel.
     * @return The transaction handle.
     * @throws BadRequestException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ForbiddenException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws InterruptedException The operation was interrupted.
     */
    public String bulkCreateSubmodels(List<SubmodelDescriptor> submodels)
            throws BadRequestException, UnauthorizedException, ForbiddenException, InternalServerErrorException, InterruptedException {
        ConstraintHelper.validateSubmodels(submodels);
        return transactionService.createSubmodels(submodels);
    }


    /**
     * Updates the given Submodels.
     *
     * @param submodels The desired Submodels.
     * @return The transaction handle.
     * @throws BadRequestException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ForbiddenException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws InterruptedException The operation was interrupted.
     */
    public String bulkUpdateSubmodels(List<SubmodelDescriptor> submodels)
            throws BadRequestException, UnauthorizedException, ForbiddenException, InternalServerErrorException, InterruptedException {
        ConstraintHelper.validateSubmodels(submodels);
        return transactionService.updateSubmodels(submodels);
    }


    /**
     * Bulk operation for deleting multiple submodel descriptors with the given IDs.
     *
     * @param submodelIdentifiers The ID of the desired Submodels.
     * @return The transaction handle.
     * @throws BadRequestException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ResourceNotFoundException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws InterruptedException The operation was interrupted.
     */
    public String bulkDeleteSubmodels(List<String> submodelIdentifiers)
            throws BadRequestException, UnauthorizedException, ResourceNotFoundException, InternalServerErrorException, InterruptedException {
        return transactionService.deleteSubmodels(submodelIdentifiers);
    }


    /**
     * Bulk operation for creating multiple aas descriptors.
     *
     * @param shells The desired asset administration shell descriptors.
     * @return The transaction handle.
     * @throws BadRequestException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ForbiddenException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws ResourceAlreadyExistsException When an AAS already exists.
     * @throws InterruptedException The operation was interrupted.
     */
    public String bulkCreateShells(List<AssetAdministrationShellDescriptor> shells)
            throws BadRequestException, UnauthorizedException, ForbiddenException, InternalServerErrorException, ResourceAlreadyExistsException, InterruptedException {

        ConstraintHelper.validate(shells);
        return transactionService.createShells(shells);
    }


    /**
     * Bulk operation for updating multiple aas descriptors.
     *
     * @param shells The desired aas.
     * @return The transaction handle.
     * @throws BadRequestException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ForbiddenException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws InterruptedException The execution was interrupted.
     */
    public String bulkUpdateShells(List<AssetAdministrationShellDescriptor> shells)
            throws BadRequestException, UnauthorizedException, ForbiddenException, InternalServerErrorException, InterruptedException {
        ConstraintHelper.validate(shells);
        return transactionService.updateShells(shells);
    }


    /**
     * Bulk operation for deleting multiple aas descriptors with the given IDs.
     *
     * @param shellIdentifiers The ID of the desired aas.
     * @return The transaction handle.
     * @throws BadRequestException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ResourceNotFoundException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws java.lang.InterruptedException
     */
    public String bulkDeleteShells(List<String> shellIdentifiers)
            throws BadRequestException, UnauthorizedException, ResourceNotFoundException, InternalServerErrorException, InterruptedException {
        return transactionService.deleteShells(shellIdentifiers);
    }


    /**
     * Returns the status of an asynchronously invoked bulk operation.
     *
     * @param handleId the id for retrieving the bulk operation result object.
     * @return The operation result.
     * @throws BadRequestException an error occurs.
     * @throws MovedPermanentlyException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ForbiddenException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws ResourceNotFoundException an error occurs.
     */
    public OperationResult getBulkOperationStatus(String handleId)
            throws MovedPermanentlyException, UnauthorizedException, ForbiddenException, ResourceNotFoundException, InternalServerErrorException {
        return transactionService.getStatus(handleId);
    }


    /**
     * Returns the status of an asynchronously invoked bulk operation.
     *
     * @param handleId the id for retrieving the bulk operation result object.
     * @throws BadRequestException an error occurs.
     * @throws MovedPermanentlyException an error occurs.
     * @throws UnauthorizedException an error occurs.
     * @throws ForbiddenException an error occurs.
     * @throws InternalServerErrorException an error occurs.
     * @throws ResourceNotFoundException an error occurs.
     */
    public void getBulkOperationResult(String handleId)
            throws MovedPermanentlyException, UnauthorizedException, ForbiddenException, ResourceNotFoundException, InternalServerErrorException {
        transactionService.getResult(handleId);
    }


    private void checkSubmodelIdentifiers(SubmodelDescriptor submodel) throws BadRequestException {
        Ensure.requireNonNull(submodel, SUBMODEL_NOT_NULL_TXT);
        if ((submodel.getId() == null) || (submodel.getId().isEmpty())) {
            throw new BadRequestException("no Submodel identification provided");
        }
    }


    private void checkShellIdentifiers(AssetAdministrationShellDescriptor aas) throws BadRequestException {
        Ensure.requireNonNull(aas, AAS_NOT_NULL_TXT);
        if ((aas.getId() == null) || (aas.getId().isEmpty())) {
            throw new BadRequestException("no AAS Identification provided");
        }
    }

}
