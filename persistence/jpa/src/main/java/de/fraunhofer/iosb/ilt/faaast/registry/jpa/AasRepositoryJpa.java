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
package de.fraunhofer.iosb.ilt.faaast.registry.jpa;

import de.fraunhofer.iosb.ilt.faaast.registry.core.AbstractAasRepository;
import de.fraunhofer.iosb.ilt.faaast.registry.core.exception.ResourceAlreadyExistsException;
import de.fraunhofer.iosb.ilt.faaast.registry.core.exception.ResourceNotFoundException;
import de.fraunhofer.iosb.ilt.faaast.registry.core.model.AssetLink;
import de.fraunhofer.iosb.ilt.faaast.registry.core.query.json.Query;
import de.fraunhofer.iosb.ilt.faaast.registry.jpa.model.JpaAssetAdministrationShellDescriptor;
import de.fraunhofer.iosb.ilt.faaast.registry.jpa.model.JpaSubmodelDescriptor;
import de.fraunhofer.iosb.ilt.faaast.registry.jpa.model.JpaSubmodelDescriptorStandalone;
import de.fraunhofer.iosb.ilt.faaast.registry.jpa.util.EntityManagerHelper;
import de.fraunhofer.iosb.ilt.faaast.registry.jpa.util.ModelTransformationHelper;
import de.fraunhofer.iosb.ilt.faaast.service.model.api.paging.Page;
import de.fraunhofer.iosb.ilt.faaast.service.model.api.paging.PagingInfo;
import de.fraunhofer.iosb.ilt.faaast.service.util.Ensure;
import de.fraunhofer.iosb.ilt.faaast.service.util.FaaastConstants;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.eclipse.digitaltwin.aas4j.v3.model.AssetAdministrationShellDescriptor;
import org.eclipse.digitaltwin.aas4j.v3.model.AssetKind;
import org.eclipse.digitaltwin.aas4j.v3.model.SubmodelDescriptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;


/**
 * Relational database implementation of the Repository.
 */
@Repository
public class AasRepositoryJpa extends AbstractAasRepository {

    private static final Logger LOGGER = LoggerFactory.getLogger(AasRepositoryJpa.class);

    @PersistenceContext
    private EntityManager entityManager;

    private final Map<Integer, TransactionStatus> transactions = new ConcurrentHashMap<>();
    private final AtomicInteger transactionCounter = new AtomicInteger(0);
    private PlatformTransactionManager txManager;

    @Autowired
    public AasRepositoryJpa(PlatformTransactionManager txManager) {
        this.txManager = txManager;
    }


    /**
     * Constructor with EntityManager as parameter.
     * Used only for unit test.
     *
     * @param entityManager The desired EntityManager.
     */
    public AasRepositoryJpa(EntityManager entityManager) {
        this.entityManager = entityManager;
    }


    @Override
    public Page<AssetAdministrationShellDescriptor> getAASs(String assetType, AssetKind assetKind, PagingInfo paging) {
        return EntityManagerHelper.getPagedAas(entityManager, assetType, assetKind, readLimit(paging), readCursor(paging));
    }


    @Override
    public AssetAdministrationShellDescriptor getAAS(String aasId) throws ResourceNotFoundException {
        Ensure.requireNonNull(aasId, "id must be non-null");
        AssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        Ensure.requireNonNull(aas, buildAASNotFoundException(aasId));
        return aas;
    }


    @Override
    public Page<String> getAASIdentifiersByAssetLink(List<AssetLink> assetLinks, PagingInfo pagingInfo) {
        Ensure.requireNonNull(assetLinks, "specificAssetIds must be non-null");
        List<AssetAdministrationShellDescriptor> prefilteredDescriptors = filterDescriptorsByGlobalAssetId(assetLinks);

        // We already filtered for global asset id -> No need to add it to specific asset ids again
        return filterAssetAdministrationShellDescriptorsByAssetLink(prefilteredDescriptors, assetLinks, pagingInfo);
    }


    @Override
    public AssetAdministrationShellDescriptor create(AssetAdministrationShellDescriptor descriptor) throws ResourceAlreadyExistsException {
        AssetAdministrationShellDescriptor retval;
        if (!transactions.isEmpty()) {
            retval = doCreate(descriptor);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                retval = doCreate(descriptor);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
        return retval;
    }


    @Override
    public void deleteAAS(String aasId) throws ResourceNotFoundException {
        if (!transactions.isEmpty()) {
            doDeleteAAS(aasId);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                doDeleteAAS(aasId);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
    }


    @Override
    public AssetAdministrationShellDescriptor update(String aasId, AssetAdministrationShellDescriptor descriptor) {
        AssetAdministrationShellDescriptor retval;
        if (!transactions.isEmpty()) {
            retval = doUpdate(aasId, descriptor);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                retval = doUpdate(aasId, descriptor);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
        return retval;
    }


    @Override
    public Page<SubmodelDescriptor> getSubmodels(String aasId, PagingInfo paging) throws ResourceNotFoundException {
        ensureAasId(aasId);
        AssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        Ensure.requireNonNull(aas, buildAASNotFoundException(aasId));
        List<SubmodelDescriptor> list = aas.getSubmodelDescriptors();
        return getPage(list, readCursor(paging), list.size());
    }


    @Override
    public Page<SubmodelDescriptor> getSubmodels(PagingInfo paging) {
        return EntityManagerHelper.getAllPaged(entityManager, JpaSubmodelDescriptorStandalone.class, SubmodelDescriptor.class, readLimit(paging), readCursor(paging));
    }


    @Override
    public SubmodelDescriptor getSubmodel(String aasId, String submodelId) throws ResourceNotFoundException {
        ensureAasId(aasId);
        ensureSubmodelId(submodelId);
        AssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        Ensure.requireNonNull(aas, buildAASNotFoundException(aasId));

        List<SubmodelDescriptor> submodels = aas.getSubmodelDescriptors();
        Optional<SubmodelDescriptor> submodel = submodels.stream()
                .filter(x -> Objects.nonNull(x.getId())
                        && Objects.equals(x.getId(), submodelId))
                .findAny();
        Ensure.require(submodel.isPresent(), buildSubmodelNotFoundInAASException(aasId, submodelId));
        return submodel.get();
    }


    @Override
    public SubmodelDescriptor getSubmodel(String submodelId) throws ResourceNotFoundException {
        ensureSubmodelId(submodelId);
        SubmodelDescriptor submodel = fetchSubmodelStandalone(submodelId);
        Ensure.requireNonNull(submodel, buildSubmodelNotFoundException(submodelId));
        return submodel;
    }


    @Override
    public SubmodelDescriptor addSubmodel(String aasId, SubmodelDescriptor descriptor) throws ResourceNotFoundException, ResourceAlreadyExistsException {
        SubmodelDescriptor retval = null;
        if (!transactions.isEmpty()) {
            retval = doAddSubmodel(aasId, descriptor);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                retval = doAddSubmodel(aasId, descriptor);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
        return retval;
    }


    @Override
    public SubmodelDescriptor addSubmodel(SubmodelDescriptor descriptor) throws ResourceAlreadyExistsException {
        SubmodelDescriptor retval = null;
        if (!transactions.isEmpty()) {
            retval = doAddSubmodel(descriptor);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                retval = doAddSubmodel(descriptor);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
        return retval;
    }


    @Override
    public void deleteSubmodel(String aasId, String submodelId) throws ResourceNotFoundException {
        if (!transactions.isEmpty()) {
            doDeleteSubmodel(aasId, submodelId);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                doDeleteSubmodel(aasId, submodelId);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
    }


    @Override
    public void deleteSubmodel(String submodelId) throws ResourceNotFoundException {
        if (!transactions.isEmpty()) {
            doDeleteSubmodel(submodelId);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                doDeleteSubmodel(submodelId);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }

        }
    }


    @Override
    public int startTransaction() {
        int retval = 0;
        if (txManager != null) {
            retval = transactionCounter.incrementAndGet();
            LOGGER.debug("startTransaction {}", retval);
            transactions.put(retval, txManager.getTransaction(null));
        }
        return retval;
    }


    @Override
    public void commitTransaction(int nr) {
        LOGGER.debug("commitTransaction {}", nr);
        if (txManager != null) {
            TransactionStatus transaction = transactions.get(nr);
            if ((transaction == null) || (transaction.isCompleted())) {
                LOGGER.info("transaction already completed");
            }
            else {
                txManager.commit(transaction);
            }
            transactions.remove(nr);
        }
    }


    @Override
    public void rollbackTransaction(int nr) {
        LOGGER.debug("rollbackTransaction {}", nr);
        if (txManager != null) {
            TransactionStatus transaction = transactions.get(nr);
            if ((transaction == null) || (transaction.isCompleted())) {
                LOGGER.info("transaction already completed");
            }
            else {
                txManager.rollback(transaction);
            }
            transactions.remove(nr);
        }
    }


    @Override
    public void clear() {
        throw new UnsupportedOperationException("clear not implemented");
    }


    @Override
    public boolean getTransactionActive() {
        return !transactions.isEmpty();
    }


    @Override
    public SubmodelDescriptor updateSubmodel(String submodelId, SubmodelDescriptor descriptor) {
        SubmodelDescriptor retval;
        if (!transactions.isEmpty()) {
            retval = doUpdateSubmodel(submodelId, descriptor);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                retval = doUpdateSubmodel(submodelId, descriptor);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
        return retval;
    }


    @Override
    public SubmodelDescriptor updateSubmodel(String aasId, String submodelId, SubmodelDescriptor descriptor) throws ResourceNotFoundException {
        SubmodelDescriptor retval;
        if (!transactions.isEmpty()) {
            retval = doUpdateSubmodel(aasId, submodelId, descriptor);
        }
        else {
            // use internal transaction
            int nr = startTransaction();
            try {
                retval = doUpdateSubmodel(aasId, submodelId, descriptor);
                commitTransaction(nr);
            }
            catch (Exception ex) {
                rollbackTransaction(nr);
                throw ex;
            }
        }
        return retval;
    }


    private void doDeleteAAS(String aasId) throws ResourceNotFoundException {
        ensureAasId(aasId);
        AssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        Ensure.requireNonNull(aas, buildAASNotFoundException(aasId));
        entityManager.remove(aas);
    }


    private AssetAdministrationShellDescriptor doCreate(AssetAdministrationShellDescriptor descriptor) throws ResourceAlreadyExistsException {
        ensureDescriptorId(descriptor);
        AssetAdministrationShellDescriptor aas = fetchAAS(descriptor.getId());
        Ensure.require(Objects.isNull(aas), buildAASAlreadyExistsException(descriptor.getId()));
        JpaAssetAdministrationShellDescriptor result = ModelTransformationHelper.convertAAS(descriptor);
        entityManager.persist(result);
        return result;
    }


    private AssetAdministrationShellDescriptor doUpdate(String aasId, AssetAdministrationShellDescriptor descriptor) {
        ensureAasId(aasId);
        ensureDescriptorId(descriptor);
        AssetAdministrationShellDescriptor retval;
        JpaAssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        // since AAS version 3.1, PUT can also create the considered resource, not only replace it
        // when the AAS is created, the descriptor is returned, if it's updated, null is returned.
        boolean update = false;
        if (aas != null) {
            // This remove operation is necessary, as aasId can possibly be another ID than the one in descriptor.
            entityManager.remove(aas);
            update = true;
        }
        retval = entityManager.merge(new JpaAssetAdministrationShellDescriptor.Builder()
                .id(aasId)
                .from(descriptor)
                .build());
        if (update) {
            return null;
        }
        return retval;
    }


    private SubmodelDescriptor doAddSubmodel(String aasId, SubmodelDescriptor descriptor) throws ResourceNotFoundException, ResourceAlreadyExistsException {
        ensureAasId(aasId);
        ensureDescriptorId(descriptor);
        AssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        Ensure.requireNonNull(aas, buildAASNotFoundException(aasId));
        if (getSubmodelInternal(aas.getSubmodelDescriptors(), descriptor.getId()).isPresent()) {
            throw buildSubmodelAlreadyExistsException(descriptor.getId());
        }
        JpaSubmodelDescriptor submodel = ModelTransformationHelper.convertSubmodel(descriptor, aasId);
        aas.getSubmodelDescriptors().add(submodel);
        entityManager.merge(aas);
        return submodel;
    }


    private SubmodelDescriptor doAddSubmodel(SubmodelDescriptor descriptor) throws ResourceAlreadyExistsException {
        ensureDescriptorId(descriptor);
        SubmodelDescriptor submodel = fetchSubmodelStandalone(descriptor.getId());
        Ensure.require(Objects.isNull(submodel), buildSubmodelAlreadyExistsException(descriptor.getId()));
        submodel = ModelTransformationHelper.convertSubmodelStandalone(descriptor);
        entityManager.persist(submodel);
        return submodel;
    }


    private void doDeleteSubmodel(String aasId, String submodelId) throws ResourceNotFoundException {
        ensureAasId(aasId);
        ensureSubmodelId(submodelId);
        AssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        Ensure.requireNonNull(aas, buildAASNotFoundException(aasId));
        Optional<SubmodelDescriptor> submodel = getSubmodelInternal(aas.getSubmodelDescriptors(), submodelId);
        Ensure.require(submodel.isPresent(), buildSubmodelNotFoundInAASException(aasId, submodelId));
        entityManager.remove(aas);
        aas.getSubmodelDescriptors().removeIf(x -> x.getId().equals(submodelId));
        entityManager.persist(aas);
    }


    private void doDeleteSubmodel(String submodelId) throws ResourceNotFoundException {
        ensureSubmodelId(submodelId);
        SubmodelDescriptor submodel = fetchSubmodelStandalone(submodelId);
        Ensure.requireNonNull(submodel, buildSubmodelNotFoundException(submodelId));
        entityManager.remove(submodel);
    }


    private SubmodelDescriptor doUpdateSubmodel(String aasId, String submodelId, SubmodelDescriptor descriptor) throws ResourceNotFoundException {
        ensureAasId(aasId);
        ensureSubmodelId(submodelId);
        ensureDescriptorId(descriptor);
        AssetAdministrationShellDescriptor aas = fetchAAS(aasId);
        Ensure.requireNonNull(aas, buildAASNotFoundException(aasId));
        // since AAS version 3.1, PUT can also create the considered resource, not only replace it
        // when the Submodel is created, the descriptor is returned, if it's updated, null is returned.
        Optional<SubmodelDescriptor> oldSubmodel = getSubmodelInternal(aas.getSubmodelDescriptors(), submodelId);
        boolean created = oldSubmodel.isEmpty();
        if (oldSubmodel.isPresent()) {
            aas.getSubmodelDescriptors().removeIf(x -> x.getId().equals(submodelId));
            if (!submodelId.equals(descriptor.getId())) {
                entityManager.remove(oldSubmodel.get());
            }
        }
        JpaSubmodelDescriptor submodel = ModelTransformationHelper.convertSubmodel(descriptor, aasId);
        aas.getSubmodelDescriptors().removeIf(x -> x.getId().equals(submodel.getId()));
        aas.getSubmodelDescriptors().add(submodel);
        Optional<SubmodelDescriptor> retval = getSubmodelInternal(entityManager.merge(aas).getSubmodelDescriptors(), submodel.getId());
        if (retval.isPresent() && created) {
            return submodel;
        }
        else {
            return null;
        }
    }


    private SubmodelDescriptor doUpdateSubmodel(String submodelId, SubmodelDescriptor descriptor) {
        ensureSubmodelId(submodelId);
        ensureDescriptorId(descriptor);
        JpaSubmodelDescriptorStandalone submodel = fetchSubmodelStandalone(submodelId);
        // since AAS version 3.1, PUT can also create the considered resource, not only replace it
        // when the Submodel is created, the descriptor is returned, if it's updated, null is returned.
        boolean update = false;
        if (submodel != null) {
            entityManager.remove(submodel);
            update = true;
        }
        submodel = ModelTransformationHelper.convertSubmodelStandalone(descriptor);
        SubmodelDescriptor retval = entityManager.merge(submodel);
        if (update) {
            return null;
        }
        return retval;
    }


    @Override
    public Page<AssetAdministrationShellDescriptor> queryAASs(Query query, PagingInfo paging) {
        return EntityManagerHelper.getAllQueryPaged(entityManager, JpaAssetAdministrationShellDescriptor.class, AssetAdministrationShellDescriptor.class, readLimit(paging),
                readCursor(paging), query);
    }


    @Override
    public Page<SubmodelDescriptor> querySubmodels(Query query, PagingInfo paging) {
        return EntityManagerHelper.getAllQueryPaged(entityManager, JpaSubmodelDescriptorStandalone.class, SubmodelDescriptor.class, readLimit(paging),
                readCursor(paging), query);
    }


    private JpaAssetAdministrationShellDescriptor fetchAAS(String aasId) {
        try {
            return entityManager.find(JpaAssetAdministrationShellDescriptor.class, aasId);
        }
        catch (IllegalArgumentException e) {
            return null;
        }
    }


    private JpaSubmodelDescriptorStandalone fetchSubmodelStandalone(String submodelId) {
        return entityManager.find(JpaSubmodelDescriptorStandalone.class, submodelId);
    }


    private List<AssetAdministrationShellDescriptor> filterDescriptorsByGlobalAssetId(List<AssetLink> assetLinks) {
        List<AssetLink> globalAssetIds = assetLinks.stream()
                .filter(x -> FaaastConstants.KEY_GLOBAL_ASSET_ID.equalsIgnoreCase(x.getName()))
                .toList();

        String globalAssetIdString = null;

        if (globalAssetIds.size() > 1) {
            // An AAS descriptor can only have one globalAssetId.
            return new ArrayList<>();
        }
        else if (!globalAssetIds.isEmpty()) {
            AssetLink globalAssetId = globalAssetIds.get(0);
            // Disentangle specificAssetId from globalAssetId
            assetLinks.remove(globalAssetId);
            globalAssetIdString = globalAssetIds.get(0).getValue();
        }

        Map<String, String> specificAssetIdNameValueMap = new HashMap<>();
        assetLinks.forEach(id -> specificAssetIdNameValueMap.put(id.getName(), id.getValue()));

        // Pre-filter to get subset of descriptors matching most commonly defined fields in a specific asset id (name,value) and global asset id
        return EntityManagerHelper.getAas(entityManager, specificAssetIdNameValueMap, globalAssetIdString);
    }

}
