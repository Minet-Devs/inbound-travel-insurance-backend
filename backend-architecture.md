# Travel Insurance — Backend Architecture

This document describes the architecture of the Inbound Travel Health Insurance backend.
It is the reference for how the codebase is organized, how the domain model fits
together, and the conventions every contribution is expected to follow. Read it
before writing your first feature.

The `Policy`, `Benefit`, and `Visitor` shapes described below reflect the
requirements of the Ministry of Health's Mandatory Inbound Travel Health
Insurance framework — see `travel-insurance.md` for the underlying regulatory
summary and the full requirement-vs-codebase gap analysis.

## Contents

- [Travel Insurance — Backend Architecture](#travel-insurance--backend-architecture)
  - [Contents](#contents)
  - [Tech Stack](#tech-stack)
  - [Project Layout (Package by Feature)](#project-layout-package-by-feature)
  - [Core Insurance Flow](#core-insurance-flow)
  - [Users, Roles \& Organizations](#users-roles--organizations)
  - [Layering Rules](#layering-rules)
  - [Base Entity, Auditing \& Soft Delete](#base-entity-auditing--soft-delete)
  - [Conventions](#conventions)
  - [REST Resources](#rest-resources)
  - [Claim & Pre-authorization Documents](#claim--pre-authorization-documents)
  - [Messaging (RabbitMQ)](#messaging-rabbitmq)
  - [Notifications (Policy Document Email)](#notifications-policy-document-email)
  - [Visitor Bulk Upload](#visitor-bulk-upload)
  - [Minet Visitor Sync](#minet-visitor-sync)
  - [OTP (Point-of-Service Verification)](#otp-point-of-service-verification)
  - [Mobile Visitor Login (Email OTP)](#mobile-visitor-login-email-otp)
  - [Premium Receipt (Singleton Levy Rates)](#premium-receipt-singleton-levy-rates)
  - [Member Statement Report](#member-statement-report)
  - [API Documentation (Swagger)](#api-documentation-swagger)
  - [Security](#security)
  - [Database Connection Pool (HikariCP)](#database-connection-pool-hikaricp)
  - [Database Migrations (Flyway)](#database-migrations-flyway)
  - [Code Practices](#code-practices)
  - [Maven Dependencies](#maven-dependencies)

## Tech Stack

- Java 21
- Spring Boot 3.x (Web, Data JPA, Validation, Security)
- PostgreSQL (runtime) / H2 (tests)
- RabbitMQ (messaging)
- SMTP + Thymeleaf + openhtmltopdf (policy document email on visitor activation)
- Flyway (database migrations)
- Maven

## Project Layout (Package by Feature)

The codebase is organized by **feature**, not by technical layer. Each feature
package contains its own controller, service (interface + implementation),
repository, domain entity, mapper, and DTOs.

```
com.travel.insurance/
│
├── 📁 config/                              # Global configuration
│   ├── SecurityConfig.java                 # Filter chain, route rules, PasswordEncoder
│   ├── JpaAuditingConfig.java              # @EnableJpaAuditing + AuditorAware
│   ├── AsyncConfig.java                    # @EnableAsync + bounded notification/activation-email/bulk executors
│   ├── HttpClientConfig.java               # RestClientCustomizer: connect/read timeouts on all RestClients
│   ├── OpenApiConfig.java                  # Swagger/OpenAPI metadata
│   ├── RabbitConfig.java                   # Exchanges, queues, bindings
│   ├── MailProperties.java                 # app.mail.* (from address, emergency-assistance contact)
│   └── UssdProperties.java                 # ussd.feedback.* (default-scheme-name, email.to)
│
├── 📁 common/                              # Shared, feature-agnostic code
│   ├── 📁 domain/
│   │   ├── BaseEntity.java                 # @MappedSuperclass: ID, audit + soft-delete fields
│   │   └── VisitType.java                  # Enum OUTPATIENT/INPATIENT, shared by Claim & Preauthorization
│   ├── 📁 exception/
│   │   ├── GlobalExceptionHandler.java     # @RestControllerAdvice (ExchangeRateUnavailable → 503)
│   │   ├── ResourceNotFoundException.java
│   │   └── ApiError.java                   # Standard error response body
│   ├── 📁 service/
│   │   └── CurrencyConversionService.java  # KES→USD rate via ExchangeRate-API (RestClient,
│   │                                       # @Cacheable("fxRates"), 24h TTL)
│   │                                       # exposed at GET /api/v1/exchange-rate
│   ├── 📁 messaging/
│   │   └── EventPublisher.java             # Thin wrapper over RabbitTemplate
│   ├── 📁 email/
│   │   └── EmailService.java               # Thin wrapper over JavaMailSender; SMTP exchanges serialized
│   │                                       # (lock NOT held during backoff), retries transient SMTP 4xx
│   │                                       # (e.g. 432 concurrent limit) up to 3x with backoff; 7-arg send returns delivered?
│   └── 📁 util/
│
├── 📁 visitorbulk/                         # Feature: async bulk visitor upload (see Visitor Bulk Upload)
│   ├── VisitorBulkUploadController.java    # POST /api/v1/visitors/bulk (202), GET .../jobs/{id}, .../jobs/{id}/errors
│   ├── VisitorBulkUploadService(Impl).java # records the job, hands rows to the runner; owner/ADMIN access check
│   ├── VisitorBulkJobRunner.java           # @Async worker: validate, create 100-row chunks via VisitorService.createBatchForBulk; restart sweep
│   ├── VisitorBulkJob.java / VisitorBulkJobError.java, BulkJobStatus.java, repositories, dto/
│
├── 📁 notification/                        # Feature: Visitor-facing notifications
│   ├── VisitorActivatedNotificationListener.java  # @TransactionalEventListener(AFTER_COMMIT)
│   │                                       # on VisitorStatusChangedEvent / VisitorCreatedEvent;
│   │                                       # composes Visitor+Policy+VisitorBenefit+Insurer data
│   │                                       # and sends the visitor's single activation email
│   │                                       # (marked sent only if EmailService reports delivery)
│   │                                       # (certificate + Welcome Pack copy/attachment)
│   ├── ActivationEmailController.java      # POST /api/v1/visitors/by-passport/resend-activation-email
│   │                                       # ?passportNumber=… (manual resend, see Notifications section)
│   ├── PolicyDocumentController.java       # GET /api/v1/visitors/{id}/policy-documents (certificate + receipt PDF)
│   ├── ActivationEmailResendJob.java       # @Scheduled safety net: re-sends the activation email to
│   │                                       # ACTIVE visitors with activationEmailSentAt null (app.mail.resend.*:
│   │                                       # interval 10m, min-age 5m, max-age 7d, batch 50, enabled flag)
│   ├── PolicyDocumentRenderer.java         # Thymeleaf → HTML → PDF (openhtmltopdf)
│   └── PolicyDocumentData.java             # Internal template data holder (not a DTO)
│
├── 📁 minet/                               # Feature: Outbound sync to the Minet system
│   ├── MinetVisitorSyncListener.java       # @TransactionalEventListener(AFTER_COMMIT) on
│   │                                       # VisitorCreatedEvent; maps Visitor → request, never throws
│   ├── MinetController.java                # POST /api/v1/visitors/minet-sync/{passportNumber} (ADMIN, CONTACT_CENTER)
│   ├── MinetVisitorSyncService(Impl).java  # manual sync by passport: send, then set sent_to_minet
│   ├── MinetSyncResponse.java              # { visitorId, sentToMinet }
│   ├── MinetClient.java                    # RestClient: password-grant token, then POST visitor
│   ├── MinetVisitorRequest.java            # Outbound payload (dates as yyyy-MM-dd)
│   ├── MinetClaimSyncListener.java         # AFTER_COMMIT on PreauthorizationConvertedToClaimEvent; never throws
│   ├── MinetClaimSyncService(Impl).java    # builds MinetClaimRequest from a claim, sends, sets claims.sent_to_minet
│   ├── MinetClaimController.java           # POST /api/v1/claims/{id}/minet-sync (ADMIN, CONTACT_CENTER) — resend
│   ├── MinetClaimRequest.java              # Outbound inbound-claim payload
│   ├── MinetTokenResponse.java
│   └── MinetClientException.java
│
├── 📁 auth/                                # Feature: Authentication
│   ├── AuthController.java                 # /login, /refresh
│   ├── AuthService.java                    # Service interface
│   ├── AuthServiceImpl.java                # Credential checks, token issuing
│   ├── JwtTokenProvider.java               # Token creation and validation
│   └── 📁 dto/
│       ├── LoginRequest.java
│       └── TokenResponse.java
│
├── 📁 user/                                # Feature: User Management
│   ├── UserController.java                 # Web layer (@RestController)
│   ├── UserService.java                    # Service interface (business contract)
│   ├── UserServiceImpl.java                # @Service implementation
│   ├── UserRepository.java                 # Data access (extends JpaRepository)
│   ├── User.java                           # Domain entity (@Entity)
│   ├── Role.java                           # Enum: ADMIN, INSURER_USER,
│   │                                       #       PROVIDER_USER, CONTACT_CENTER, KENYA_RE
│   ├── UserMapper.java                     # Entity ⇄ DTO mapping
│   └── 📁 dto/
│       ├── UserRequest.java
│       └── UserResponse.java
│
├── 📁 insurer/                             # Feature: Insurer Management
│   ├── InsurerController.java
│   ├── InsurerService.java                 # Interface
│   ├── InsurerServiceImpl.java
│   ├── InsurerRepository.java
│   ├── Insurer.java                        # ...organizationId (nullable, → Organization)
│   ├── InsurerMapper.java
│   ├── InsurerCreatedEvent.java             # published on create; consumed below
│   ├── InsurerCreatedListener.java          # @EventListener — provisions a starter
│   │                                        # Policy via PolicyService.create
│   └── 📁 dto/
│       ├── InsurerRequest.java
│       ├── InsurerResponse.java
│       └── InsurerDetailResponse.java       # InsurerResponse + embedded policies
│                                             # (GET /api/v1/insurers/detailed only)
│
├── 📁 serviceprovider/                     # Feature: Service Provider Management
│   ├── ServiceProviderController.java
│   ├── ServiceProviderService.java         # Interface
│   ├── ServiceProviderServiceImpl.java
│   ├── ServiceProviderRepository.java
│   ├── ServiceProvider.java                # name (unique), contactEmail, contactPhone, address,
│   │                                        # county (required on create/update; nullable in the DB for
│   │                                        # legacy rows), organizationId (nullable, → Organization),
│   │                                        # longitude/latitude (nullable, BigDecimal(9,6)),
│   │                                        # minetServiceProviderId (nullable; Minet's id for the provider)
│   ├── ServiceProviderMapper.java
│   └── 📁 dto/
│       ├── ServiceProviderRequest.java
│       ├── ServiceProviderResponse.java
│       └── ServiceProviderNearbyResponse.java  # id, name, longitude, latitude, contactEmail,
│                                                 # contactPhone — GET .../nearby response shape
│
├── 📁 policy/                              # Feature: Policy Management
│   ├── PolicyController.java
│   ├── PolicyService.java                  # Interface
│   ├── PolicyServiceImpl.java
│   ├── PolicyRepository.java
│   ├── Policy.java                         # insurerId
│   ├── PolicyStatus.java                   # Enum: DRAFT, ACTIVE, EXPIRED, CANCELLED
│   ├── PolicyMapper.java
│   └── 📁 dto/
│       ├── PolicyRequest.java
│       ├── PolicyResponse.java
│       └── PolicyDetailResponse.java       # PolicyResponse + embedded global benefit catalog
│
├── 📁 benefit/                             # Feature: Benefit Catalog (global)
│   ├── BenefitController.java
│   ├── BenefitService.java                 # Interface
│   ├── BenefitServiceImpl.java
│   ├── BenefitRepository.java
│   ├── Benefit.java                        # benefitName, limitAmount (no policy link)
│   ├── BenefitMapper.java
│   └── 📁 dto/
│       ├── BenefitRequest.java
│       └── BenefitResponse.java
│
├── 📁 visitor/                             # Feature: Visitor (insured traveler) Management
│   ├── VisitorController.java
│   ├── VisitorService.java                 # Interface
│   ├── VisitorServiceImpl.java
│   ├── VisitorRepository.java
│   ├── Visitor.java                        # policyId + passport-based KYC attributes,
│   │                                       # incl. address, facePhotoUrl, reasonForTravel,
│   │                                       # underlyingConditions; plus nullable
│   │                                       # paymentReference, premiumAmountPaid
│   │                                       # (BigDecimal, 2dp), etaReference, portOfEntry,
│   │                                       # entryTimestamp, exitTimestamp
│   ├── VisitorCreatedEvent.java            # In-process event on visitor creation;
│   │                                       # consumed by visitorbenefit to seed benefits
│   ├── Gender.java                         # Enum: MALE, FEMALE, OTHER
│   ├── MaritalStatus.java                  # Enum: SINGLE, MARRIED, DIVORCED, WIDOWED
│   ├── VisitorMapper.java
│   └── 📁 dto/
│       ├── VisitorRequest.java
│       ├── VisitorResponse.java
│       ├── VisitorDetailResponse.java      # KYC + assigned visitor benefits
│       └── VisitorEntryExitUpdate.java     # exactly one of entryTimestamp /
│                                           # exitTimestamp, used by the
│                                           # by-passport entry-exit PATCH
│
├── 📁 visitorbenefit/                      # Feature: Benefits assigned to a visitor
│   ├── VisitorBenefitController.java
│   ├── VisitorBenefitService.java          # Interface
│   ├── VisitorBenefitServiceImpl.java
│   ├── VisitorBenefitRepository.java
│   ├── VisitorBenefit.java                 # visitorId, benefitId, limitAmount, expiryDate (dateIn + 90d)
│   ├── VisitorCreatedListener.java         # seeds visitor benefits from the
│   │                                       # catalog on VisitorCreatedEvent
│   ├── VisitorBenefitMapper.java
│   └── 📁 dto/
│       ├── VisitorBenefitRequest.java
│       └── VisitorBenefitResponse.java
│
├── 📁 preauthorization/                    # Feature: Pre-authorization Requests
│   ├── PreauthorizationController.java     # /api/v1/preauthorizations — the only preauth
│   │                                       # endpoints; enhancement/items have no controller
│   │                                       # of their own, folded into create/get here
│   ├── PreauthorizationService.java        # Interface
│   ├── PreauthorizationServiceImpl.java
│   ├── PreauthorizationRepository.java
│   ├── PreauthorizationEnhancementRepository.java
│   ├── PreauthorizationItemRepository.java
│   ├── Preauthorization.java               # policyId, insurerId (denormalized from Policy),
│   │                                       # visitorId, icd11CodeId, benefitId,
│   │                                       # serviceProviderId, requestedAmount,
│   │                                       # approvedAmount, visitType (optional) — the raw ask, decided via
│   │                                       # PENDING/APPROVED/PARTIALLY_APPROVED/INCOMPLETE/
│   │                                       # REJECTED (+ DISCHARGE_REQUESTED/DISCHARGE_APPROVED
│   │                                       # for inpatient stays); requestedAmount/approvedAmount are
│   │                                       # totals over all rounds
│   ├── PreauthorizationEnhancement.java    # One submission ROUND: preauthorizationId (plain
│   │                                       # UUID column, no JPA relation), roundNumber
│   │                                       # (unique per preauth; 1 = original request),
│   │                                       # medicalServiceId, requestedAmount, and the
│   │                                       # round's decision: approvedAmount, decisionReason,
│   │                                       # decidedBy, decidedAt (null = awaiting decision)
│   ├── PreauthorizationItem.java           # enhancementId (plain UUID column, no JPA
│   │                                       # relation), description, quantity, unitPrice,
│   │                                       # amount, serviceDate + per-line decision
│   │                                       # (APPROVED/DECLINED), approvedAmount,
│   │                                       # decisionComment (null while undecided)
│   ├── PreauthorizationItemDecision.java   # Enum: APPROVED, DECLINED
│   ├── PreauthorizationStatus.java         # Enum: PENDING, APPROVED, PARTIALLY_APPROVED,
│   │                                       #       INCOMPLETE, REJECTED, EXPIRED, DISCHARGE_REQUESTED,
│   │                                       #       DISCHARGE_APPROVED; rules take the visitType
│   │                                       #       (isConvertibleToClaim/acceptsEnhancement/
│   │                                       #       acceptsDocuments/isAdmitted/isAwaitingDecision);
│   │                                       #       isConvertibleToClaim() = APPROVED or
│   │                                       #       PARTIALLY_APPROVED
│   ├── PreauthorizationSpecifications.java # Filter building blocks for the list
│   ├── PreauthorizationRepositoryCustom(Impl).java # countByStatus / sum over a Specification
│   ├── PreauthorizationCsvWriter.java      # GET /export/csv rendering (BOM, formula-safe)
│   ├── PreauthorizationMapper.java
│   ├── 📁 upload/                          # Excel offline-approvals import
│   │   ├── PreauthorizationExcelParser.java        # Apache POI; "preauth-upload" sheet by header
│   │   ├── PreauthorizationUploadService.java
│   │   └── PreauthorizationUploadServiceImpl.java  # not @Transactional: one tx per row
│   └── 📁 dto/
│       ├── PreauthorizationRequest.java    # embeds medicalServiceId + preauthorizationItems
│       ├── PreauthorizationItemRequest.java
│       ├── PreauthorizationItemResponse.java
│       ├── PreauthorizationDecisionRequest.java   # status, reason, per-line `items` (or whole-round
│       │                                          # approvedAmount for a round without lines)
│       ├── PreauthorizationItemDecisionRequest.java # itemId, decision, approvedAmount, comment
│       ├── PreauthorizationEnhancementRequest.java  # new round: medicalServiceId, items (non-empty)
│       ├── PreauthorizationEnhancementResponse.java # one round with its decided/undecided lines
│       ├── PreauthorizationSearchCriteria.java      # list/summary/export query-param filters
│       ├── PreauthorizationListSummary.java         # status-tab counts + amount totals
│       ├── OfflineApproval.java            # One already-approved row from the Excel upload
│       ├── PreauthorizationUploadResponse.java     # totals + per-row results
│       ├── PreauthorizationUploadRowResult.java
│       ├── PreauthorizationUploadRowStatus.java    # CREATED, FAILED
│       └── PreauthorizationResponse.java
│
├── 📁 claim/                               # Feature: Claims Processing
│   ├── ClaimController.java
│   ├── ClaimService.java                   # Interface
│   ├── ClaimServiceImpl.java
│   ├── ClaimRepository.java
│   ├── ClaimExcelWriter.java               # Apache POI writer for the claims export
│   ├── Claim.java                          # policyId, benefitId, serviceProviderId,
│   │                                       # preauthorizationId, visitorId (all nullable
│   │                                       # except policy/benefit), insurerId (derived
│   │                                       # from the policy), claimedAmount (raw KES),
│   │                                       # currency/baseCurrency, claimedAmountBase
│   │                                       # (USD), exchangeRate + fxRateDate (snapshot
│   │                                       # at save), approvedAmount, prescription,
│   │                                       # visitType (VisitType enum,
│   │                                       # defaults to OUTPATIENT when omitted),
│   │                                       # documentIds (UUID element collection); the
│   │                                       # claim_diagnoses / claim_procedures /
│   │                                       # claim_invoices tables persist IDs only
│   ├── ClaimStatus.java                    # Enum: OPEN, SUBMITTED, UNDER_REVIEW,
│   │                                       #       APPROVED, PARTIALLY_APPROVED,
│   │                                       #       REJECTED, PAID, plus the Minet-driven AWAITING_MORE_INFORMATION,
│   │                                       #       AWAITING_PAYMENT_APPROVAL, AWAITING_CLIENT_TO_PAY, PARTIALLY_PAID,
│   │                                       #       CLOSED, INVALID, FINANCE_REJECTED, TIME_BARRED
│   ├── ClaimMapper.java
│   └── 📁 dto/
│       ├── ClaimRequest.java               # insurerId NOT accepted — derived server-side
│       ├── ClaimDecisionRequest.java
│       ├── ClaimExportRow.java             # One row of the Excel export (resolved names)
│       └── ClaimResponse.java              # embeds full visitor/insurer/invoices/
│                                           # diagnoses (ICD-11)/procedures objects
│
├── 📁 invoice/                             # Feature: claim supporting invoices
│   ├── InvoiceController.java              # /api/v1/invoices
│   ├── InvoiceService.java                 # Interface
│   ├── InvoiceServiceImpl.java
│   ├── InvoiceRepository.java
│   ├── Invoice.java                        # claimId (ID-only), invoiceNumber,
│   │                                       # issueDate, currency, totalAmount
│   │                                       # (raw KES) + exchangeRate, baseCurrency,
│   │                                       # baseTotalAmount (USD), fxRateDate snapshot
│   ├── InvoiceItem.java                    # medicalServiceId (ID-only), description, quantity,
│   │                                       # unitPrice, amount (raw KES) + baseUnitPrice,
│   │                                       # baseAmount (USD),
│   │                                       # serviceDate (owned by the invoice)
│   ├── InvoiceMapper.java
│   └── 📁 dto/
│       ├── InvoiceRequest.java
│       ├── InvoiceResponse.java
│       ├── InvoiceItemRequest.java
│       └── InvoiceItemResponse.java        # medicalServiceName resolved via
│                                           # MedicalServiceService
│
├── 📁 icd11/                               # Feature: ICD-11 diagnosis code catalog
│   ├── Icd11CodeController.java
│   ├── Icd11CodeService.java               # Interface
│   ├── Icd11CodeServiceImpl.java
│   ├── Icd11CodeRepository.java
│   ├── Icd11Code.java                      # code (unique), title
│   ├── Icd11ExcelParser.java               # parses uploaded .xlsx → code/title rows
│   ├── Icd11CodeMapper.java
│   └── 📁 dto/
│       ├── Icd11CodeResponse.java
│       └── Icd11ImportResult.java          # totalRows, inserted, updated, skipped
│
├── 📁 department/                          # Feature: Department catalog
│   ├── DepartmentController.java
│   ├── DepartmentService.java              # Interface
│   ├── DepartmentServiceImpl.java
│   ├── DepartmentRepository.java
│   ├── Department.java                     # name (unique) — nothing else
│   ├── DepartmentMapper.java
│   └── 📁 dto/
│       ├── DepartmentRequest.java
│       └── DepartmentResponse.java
│
├── 📁 touristattraction/                   # Feature: Tourist attractions (USSD "nearest attraction" lookup)
│   ├── TouristAttractionController.java    # /api/v1/tourist-attractions (CRUD)
│   ├── TouristAttractionService.java       # Interface (+ searchByName)
│   ├── TouristAttractionServiceImpl.java   # Exact → contains → typo-tolerant ranked search
│   ├── TouristAttractionRepository.java
│   ├── TouristAttraction.java              # name (unique), county — both required
│   ├── TouristAttractionMapper.java
│   ├── NameMatcher.java                    # package-private: normalise + approximate-substring edit distance
│   └── 📁 dto/
│       ├── TouristAttractionRequest.java
│       └── TouristAttractionResponse.java
│
├── 📁 organization/                        # Feature: Organization directory (name, type, email, phone, address, city, county)
│   ├── OrganizationController.java
│   ├── OrganizationService.java            # Interface
│   ├── OrganizationServiceImpl.java
│   ├── OrganizationRepository.java
│   ├── Organization.java                   # name (unique), organizationType, email, phoneNumber, address,
│   │                                        # city, county (required for SERVICE_PROVIDER type),
│   │                                        # logoUrl, policyToken, notificationEmail,
│   │                                        # notificationEmailPassword (encrypted), host, port,
│   │                                        # esignature, longitude/latitude (nullable, BigDecimal(9,6)),
│   │                                        # minetServiceProviderId (SERVICE_PROVIDER only)
│   │                                        # — all optional
│   ├── OrganizationType.java                # enum: ADMIN, INSURER, SERVICE_PROVIDER, REINSURER
│   ├── OrganizationMapper.java
│   ├── OrganizationCreatedEvent.java         # organizationId + longitude/latitude (mirrors the
│   │                                         # create request, see below); published on
│   │                                         # create, consumed below
│   ├── OrganizationCreatedListener.java      # @EventListener — provisions the matching
│   │                                         # Insurer/ServiceProvider for organizationType
│   │                                         # INSURER/SERVICE_PROVIDER (ADMIN and REINSURER are no-ops)
│   ├── OrganizationUpdatedEvent.java         # organizationId + longitude/latitude (null = "leave
│   │                                         # the linked ServiceProvider's location unchanged");
│   │                                         # published on update/patch, consumed below
│   ├── OrganizationUpdatedListener.java      # @EventListener — mirrors the update into the
│   │                                         # matching Insurer/ServiceProvider (found via
│   │                                         # organizationId), if one exists; no-op otherwise
│   └── 📁 dto/
│       ├── OrganizationRequest.java
│       └── OrganizationResponse.java
│
├── 📁 medicalservice/                      # Feature: Service catalog (belongs to a department)
│   ├── MedicalServiceController.java
│   ├── MedicalServiceService.java          # Interface
│   ├── MedicalServiceServiceImpl.java
│   ├── MedicalServiceRepository.java
│   ├── MedicalService.java                 # name, departmentId (unique per department)
│   ├── MedicalServiceExcelParser.java      # parses uploaded .xlsx → service/department rows
│   ├── MedicalServiceMapper.java
│   └── 📁 dto/
│       ├── MedicalServiceRequest.java
│       ├── MedicalServiceResponse.java
│       └── MedicalServiceImportResult.java  # totalRows, departmentsCreated,
│                                            # servicesInserted, servicesSkipped
│
├── 📁 report/                               # Feature: Claim receipts & provider reports
│   ├── ReportController.java                # /api/v1/reports — claim receipt + provider report + visitor Excel export
│   ├── ReportService.java                   # Interface
│   ├── ReportServiceImpl.java               # PDF (Thymeleaf + openhtmltopdf), Excel (POI),
│   │                                       # JSON paginated provider report
│   └── 📁 dto/
│       ├── ClaimReceiptResponse.java        # Full claim breakdown for receipt PDF
│       ├── ClaimInvoiceGroup.java           # Invoice with nested line items
│       ├── ClaimLineItem.java               # Service name, department, qty, price, amount
│       ├── ProviderClaimReportRow.java      # Per-row for provider report
│       ├── ProviderClaimReportSummary.java  # Aggregate totals + status counts
│       └── ProviderClaimReportResponse.java # Wraps summary + paginated rows
│
├── 📁 memberstatement/                     # Feature: Member Statement Report
│   ├── MemberStatementController.java      # /api/v1/member-statements
│   ├── MemberStatementService.java         # Interface
│   ├── MemberStatementServiceImpl.java     # Fan-in: VisitorService, VisitorBenefitService,
│   │                                       # PolicyService, ClaimService, BenefitService,
│   │                                       # ServiceProviderService
│   ├── MemberStatementExportType.java      # Enum: PDF, EXCEL
│   ├── MemberStatementExcelWriter.java     # POI XLSX builder (same plain-cells convention
│   │                                       # as ProcedureUploadWorkbooks)
│   ├── MemberStatementPdfRenderer.java     # Thymeleaf → openhtmltopdf, same pipeline as
│   │                                       # PolicyDocumentRenderer (templates/member-statement.html)
│   └── 📁 dto/
│       ├── MemberStatementResponse.java    # memberName/passportNumber/policyId +
│       │                                   # benefits (List<VisitorBenefitResponse>,
│       │                                   # reused as-is) + transactions
│       └── MemberStatementTransaction.java # one row per Claim (not per Invoice)
│
├── 📁 ussd/                                # Feature: USSD Gateway & Self-Service
│   ├── 📁 config/
│   │   └── RedisConfig.java                # RedisTemplate<String, UssdSession>
│   ├── 📁 controller/
│   │   └── UssdController.java             # POST /ussd/handle (form-encoded & JSON)
│   ├── 📁 domain/
│   │   ├── UssdSession.java                # Redis-backed session state model
│   │   └── ProviderPanelEntry.java         # POJO: area, town, county, providerName, address, services
│   │                                       # (legacy Excel panel — no longer used by the USSD flow)
│   ├── 📁 dto/
│   │   ├── UssdRequest.java                # Gateway request payload
│   │   └── UssdResponse.java               # CON / END response text
│   ├── 📁 service/
│   │   ├── UssdService.java                # Interface
│   │   ├── UssdServiceImpl.java            # State machine (Find Hospital, Feedback); Find Hospital
│   │   │                                   # calls ServiceProviderService.searchByCounty / searchByCity
│   │   ├── ProviderPanelLoader.java        # Legacy: parses provider-panel.xlsx on startup (unused by USSD)
│   │   └── ProviderPanelService.java       # Legacy: in-memory Excel search (unused by USSD)
│   └── 📁 utils/
│       └── UssdSessionManager.java         # Redis session TTL (180s) & input tracker
│
├── 📁 premiumreceipt/                      # Feature: Premium Receipt (singleton levy rates)
│   ├── PremiumReceiptController.java
│   ├── PremiumReceiptService.java          # Interface
│   ├── PremiumReceiptServiceImpl.java
│   ├── PremiumReceiptRepository.java
│   ├── PremiumReceipt.java                 # totalPremium (flat, all ages),
│   │                                        # pcfLevy, insurancePremiumLevy, stampDuty, trainingLevy
│   │                                        # — one fixed row, no create/delete
│   ├── PremiumReceiptMapper.java
│   └── 📁 dto/
│       ├── PremiumReceiptPatchRequest.java
│       └── PremiumReceiptResponse.java
│
└── TravelInsuranceApplication.java         # @SpringBootApplication entry point
```

## Core Insurance Flow

```
Benefit                                   (a global catalog of named benefits with limits,
                                           not scoped to any policy)

Policy
   │
   ├──1:N── Visitor ──1:N── VisitorBenefit  (the insured travelers and the benefits
   │            (KYC record;   assigned to them; each row references a global
   │             holds policyId) Benefit and snapshots its own limitAmount)
   │
   ├──1:N── Preauthorization ──0:1── Claim
   │            (provider asks for approval  (a claim may reference the
   │             before rendering a service)  pre-authorization that authorized it)
   ├──1:N── Claim ──1:N── Invoice           (supporting invoices; each invoice
   │            (claims may also arrive     references a MedicalService by ID and
   │             without a pre-auth, e.g.    owns its invoice_items)
   │             reimbursement of out-of-
   │             pocket costs)
   │
   └── MedicalService ──0:1── Invoice       (ID-only; the service name is resolved
                                            into InvoiceResponse via the
                                            MedicalServiceService — no JPA relation)
```

- A **Policy** is the insurance contract. It references a single backing
  insurer (`insurerId`) and carries a status, but no cover dates of its own —
  one policy covers many visitors, each entering and leaving on their own
  schedule, so a fixed date range doesn't belong at the policy level. Every
  policy allows a single cover-period range (1 day up to 12 months), enforced
  per visitor instead (see below). A policy holds no treatment-level detail.
  `GET /api/v1/policies/{id}` and the paged
  `GET /api/v1/policies` return `PolicyDetailResponse` rows that embed the
  benefit catalog under `benefits`; since benefits are global (see below),
  every policy carries the whole catalog. `PolicyController` fetches it once
  via `BenefitService.listAll()` and attaches it to each policy.
  `PolicyDetailResponse` also carries `insurerName`, resolved via
  `InsurerService.namesByIds` (batched across the page for the list endpoint
  to avoid N+1 lookups). Create/update return plain `PolicyResponse` rows
  without benefits or `insurerName`.
- Since a policy backs exactly one insurer (`Policy.insurerId`), `InsurerResponse`
  (returned by `POST/GET/PUT /api/v1/insurers` and the paged `GET
  /api/v1/insurers`) carries a `policyId` field alongside the insurer's own
  fields — resolved via `PolicyService.findPolicyIdByInsurerId`
  (`PolicyRepository.findFirstByInsurerId`). `InsurerServiceImpl` depends on
  `PolicyService` for this, injected with `@Lazy` to avoid a circular bean
  dependency with `PolicyServiceImpl`'s existing dependency on `InsurerService`
  (`InsurerService.exists()` during policy validation).
- `GET /api/v1/insurers/detailed` returns every insurer as
  `InsurerDetailResponse` (`InsurerResponse` + `policies`), additionally
  embedding the full list of policies backed by that insurer via
  `PolicyService.listByInsurerId` (`PolicyRepository.findAllByInsurerId`,
  unpaged) — in practice at most one, since the relationship is one-to-one,
  but the method stays list-shaped for forward compatibility. This is
  deliberately an **additional** endpoint, not a change to the existing `GET
  /api/v1/insurers`/`GET /api/v1/insurers/{id}` shape — unlike
  `PolicyDetailResponse` and `VisitorDetailResponse`, which replaced their
  plain counterparts on the existing routes. `InsurerController` composes the
  detailed response itself from `InsurerService` + `PolicyService`
  (controller-level fan-in, same as `VisitorController.toDetail()`).
- `Insurer` carries outbound-email/e-signature settings used for policy
  document notifications: `notificationEmail`, `notificationEmailPassword`,
  `host`, `port`, `esignature`. All are accepted on the `InsurerRequest`
  (create/update). `notificationEmailPassword` is a credential and is
  encrypted at rest via `EncryptedStringConverter` (same pattern as
  `Visitor`'s PII columns — see "Security") and is deliberately **omitted**
  from `InsurerResponse`/`InsurerDetailResponse`; the other four fields are
  returned as plain values.
- These outbound-email settings are consumed by
  `VisitorActivatedNotificationListener` when it emails a visitor's policy
  certificate. It loads the backing `Insurer` as an **entity** via
  `InsurerService.getEntityById(UUID id)` (mirroring `PolicyService`/
  `VisitorService`'s existing `getEntityById`) rather than `getById`'s DTO,
  since `notificationEmailPassword` is intentionally never exposed on
  `InsurerResponse` and the decrypted value is only obtainable by loading the
  entity (decryption happens transparently via `EncryptedStringConverter` on
  load). If the insurer's `host`, `port`, `notificationEmail`, and
  `notificationEmailPassword` are **all** non-blank, the certificate is sent
  through a `JavaMailSender` built from those credentials
  (`common.email.SmtpCredentials` / `SmtpSenderFactory` /
  `DefaultSmtpSenderFactory`, wired into `EmailService` alongside the
  app-wide autoconfigured `JavaMailSender`), with `from` set to the
  insurer's `notificationEmail`. Otherwise it falls back entirely to the
  global `spring.mail.*` sender and `app.mail.from` — the `from` address and
  the SMTP relay are always resolved together, never mixed, to avoid
  SPF/relay rejection. `EmailService` stays domain-agnostic: the override is
  passed in as a generic `SmtpCredentials` record, and `EmailServiceTest`
  exercises the override path entirely against a mocked `SmtpSenderFactory`
  — no test ever opens a real SMTP connection. `Insurer.esignature`, when
  set, is normalized the same way as `logoUrl` (`LogoUrlNormalizer`, e.g.
  for Dropbox share links) and rendered as an image in the certificate's
  signature block (`policy-certificate.html`'s `.sign` table), replacing the
  default "No wet signature required" copy with "Digitally signed by the
  underwriter" so the certificate reads as genuinely signed when an insurer
  has provided one. On the certificate's schedule of benefits, the benefit
  "Emergency Medical Transportation/Evacuation" is rendered as "… within Kenya
  Only" (`PolicyDocumentRenderer.certificateLabel`); the catalog name is unchanged.
- **Benefit** is a standalone **global catalog** entry: a `benefitName` (free
  text) and a `limitAmount` (limit of cover). It is no longer scoped to a
  policy — there is no `policyId` or fixed `BenefitType` enum. The catalog is
  managed directly through full CRUD (`POST/GET/PUT/DELETE /api/v1/benefits`);
  names are not required to be unique. Consumption is not tracked against the
  limit. Because there is no policy link, a policy's `benefits` in
  `PolicyDetailResponse` is simply the entire catalog. Other features
  reference a benefit by ID only: `VisitorBenefit`, `Preauthorization` and
  `Claim` validate that the referenced benefit exists (via
  `BenefitService.getEntityById`), but no longer that it belongs to a
  particular policy.
- **ICD-11 Code** is a reference catalog of diagnosis codes, each a unique
  `code` and a `title`. It is bulk-loaded by an admin uploading an `.xlsx`
  workbook to `POST /api/v1/icd11-codes/import` (multipart; `Icd11ExcelParser`
  locates the `code`/`title` header columns case-insensitively). The import
  upserts by `code` — existing codes are updated, new ones inserted, blank rows
  skipped — and returns an `Icd11ImportResult` count summary, so re-uploading
  the same file is idempotent. Lookups use `GET /api/v1/icd11-codes?query=…`
  (matches code or title, paged), `GET /api/v1/icd11-codes/search?title=…`
  (title-only substring match, paged — the diagnosis picker use case),
  `GET /api/v1/icd11-codes/{code}` and `GET /api/v1/icd11-codes/by-id/{id}`
  (resolves a claim's `diagnosisIds` back to code/title for display). Import is restricted to `ADMIN`; the read
  endpoints are open to any authenticated user.
- A **Department** is a plain name-only catalog entry (e.g. `PHARMACY`,
  `LABORATORY`) — nothing beyond the `BaseEntity` fields and a unique `name`.
  A **MedicalService** belongs to exactly one department, referenced by
  `departmentId` (ID-only, same convention as every other cross-feature
  reference — no JPA relation), and its `name` is unique per department rather
  than globally, so two departments may each have an identically-named
  service. `GET /api/v1/departments/{id}` never embeds that department's
  services — callers fetch them separately via
  `GET /api/v1/medical-services?departmentId=…&serviceName=…` (paged; both
  optional — `serviceName` is a case-insensitive "contains" match) or
  `GET /api/v1/medical-services/by-department/{departmentId}` (unpaged),
  keeping department reads cheap regardless of catalog size.
  `MedicalServiceResponse` additionally carries the owning department's
  `departmentName` (resolved through `DepartmentService.namesByIds`; `null` if
  the department has since been deleted), the same "resolve the display name,
  don't nest the entity" shape already used by `VisitorBenefitResponse`.
  Both catalogs are bulk-loaded from the master list: an admin uploads a
  two-column (`service`/`department`) `.xlsx` workbook to
  `POST /api/v1/medical-services/import` (multipart;
  `MedicalServiceExcelParser` locates the header columns case-insensitively,
  mirroring `Icd11ExcelParser`). For each row, `MedicalServiceServiceImpl`
  resolves the department by exact name — creating it via
  `DepartmentService.findOrCreateByName` if it doesn't exist yet, caching the
  lookup within the run so a department referenced by hundreds of rows is
  only resolved once — then upserts the service by (`name`, `departmentId`);
  rows with a blank service or department name, or a service already present
  in that department, are skipped. The returned `MedicalServiceImportResult`
  reports `totalRows`/`departmentsCreated`/`servicesInserted`/`servicesSkipped`,
  so re-uploading the same file is idempotent (a second run reports zero
  inserted/created). Writes (create/update/delete/import) on both
  `/api/v1/departments` and `/api/v1/medical-services` are restricted to
  `ADMIN`; reads are open to any authenticated user.
- An **Organization** is a standalone directory entry — `name` (unique),
  `organizationType` (enum: `ADMIN`, `INSURER`, `SERVICE_PROVIDER`, `REINSURER`), `email`,
  `phoneNumber`, `address`, `city`, `county` — with plain CRUD
  (`/api/v1/organizations`), following the same shape as Department. It is
  unrelated to the `organizationId` column described in
  [Users, Roles & Organizations](#users-roles--organizations), which points at
  an `Insurer` or `ServiceProvider` row rather than this entity. Writes are
  restricted to `ADMIN`; reads are open to any authenticated user.
  `GET /api/v1/organizations?organizationType=…` (paged) filters the list by
  type; the parameter is optional and omitting it returns all organizations.
  It also carries the same optional `logoUrl` (normalized via
  `LogoUrlNormalizer`, same as `Insurer`), an optional `policyToken` (`Long`,
  same meaning as `Insurer.policyToken` — see
  [Policy Tokenization (Quota Management)](#policy-tokenization-quota-management)), and
  outbound-email/e-signature settings as `Insurer` — `notificationEmail`,
  `notificationEmailPassword` (encrypted at rest via
  `EncryptedStringConverter`, never returned in `OrganizationResponse`),
  `host`, `port`, `esignature`. For an `INSURER`-type organization, all of
  these (including `logoUrl` and `policyToken`) are carried across to the
  provisioned `Insurer` by `OrganizationCreatedListener` below;
  `ServiceProvider` has no equivalent fields, so `SERVICE_PROVIDER`
  organizations don't carry any of this. `county` is optional for other
  types but **required for `SERVICE_PROVIDER`**: `OrganizationServiceImpl`
  rejects a create/update of a `SERVICE_PROVIDER` organization with a
  missing/blank `county` via `IllegalArgumentException` (→ 400). The
  listener copies it onto the provisioned `ServiceProvider.county`, which is
  what the USSD "Find Hospital" county search reads (see
  [USSD Find Hospital](#ussd-provider-panel-find-hospital)).
  `OrganizationUpdatedListener` re-syncs it on later `PUT`s
  (`OrganizationPatchRequest` has no `county`, so `PATCH` can't change it).
  `OrganizationRequest`/
  `OrganizationPatchRequest` also accept optional `longitude`/`latitude`
  (`@DecimalMin`/`@DecimalMax`-validated to the standard -180..180/-90..90
  ranges), persisted on `Organization` itself (`BigDecimal(9,6)`, nullable)
  and exposed on `OrganizationResponse` — meaningful only for
  `SERVICE_PROVIDER`-type organizations, and also propagated to the linked
  `ServiceProvider`; see the `Organization` → `Insurer`/`ServiceProvider`
  provisioning notes below.
- An **Organization** also carries an optional `minetServiceProviderId`
  (`organizations.minet_service_provider_id`, `varchar(255)`, max 255 on
  `OrganizationRequest`/`OrganizationPatchRequest`, returned in `OrganizationResponse`).
  It is only kept when `organizationType` is `SERVICE_PROVIDER` (always stored as null
  otherwise); the value is trimmed and a blank string clears it. On `PATCH`, omitted/null
  leaves it unchanged. `OrganizationCreatedListener`/`OrganizationUpdatedListener` pass it
  to the linked `ServiceProvider` (null there = leave unchanged, per the next bullet).
- A **ServiceProvider** carries `minetServiceProviderId` (`service_providers.minet_service_provider_id`,
  nullable `varchar(255)`): the provider's identifier in Minet's system, to be used when claims are sent
  to Minet. It is set through `PUT /api/v1/service-providers/{id}` (`ServiceProviderRequest.minetServiceProviderId`,
  max 255) and returned in `ServiceProviderResponse`. On update, **omitted/null leaves the stored value
  unchanged** (so organization-driven updates via `OrganizationUpdatedListener` never wipe it) and a
  **blank string clears it**; the value is trimmed. It is not unique-constrained.
- A **ServiceProvider** carries `longitude`/`latitude`
  (`BigDecimal(9,6)`, nullable — set via its own `ServiceProviderRequest`, or
  indirectly through a linked `SERVICE_PROVIDER`-type `Organization`, see
  above). `GET /api/v1/service-providers` accepts an optional `name` query param (case-insensitive
  "contains" match, paged; blank/absent returns all). `GET /api/v1/service-providers/nearby?lat=…&lng=…&radiusKm=…`
  (`@DecimalMin`/`@DecimalMax`-validated the same way, `radiusKm` must be
  `> 0`) returns every non-deleted `ServiceProvider` with both coordinates
  set whose great-circle (Haversine) distance from `(lat, lng)` is within
  `radiusKm`, closest first, as a list of `ServiceProviderNearbyResponse`
  (`id`, `name`, `longitude`, `latitude`, `contactEmail`, `contactPhone`) —
  `200` with an empty list when nothing matches, never `404`. Distance is
  computed in-app (`ServiceProviderServiceImpl.findNearby`) rather than in
  the database — there's no PostGIS/spatial extension in this project.
  Access follows the rest of `/api/v1/service-providers/**`: `ADMIN` or
  `PROVIDER_USER` only (`SecurityConfig`), except: the paged list
  `GET /api/v1/service-providers`, which `CONTACT_CENTER` and `VISITOR` may also call; `GET .../nearby`
  (`ADMIN`, `PROVIDER_USER`, `VISITOR`); and `GET .../{id}`, which `VISITOR` may also call. Visitors get the
  same full response as staff, and cannot edit or delete (`PUT`/`DELETE` stay `ADMIN`/`PROVIDER_USER`).
- A **TouristAttraction** (`name` unique, case-insensitively at the service
  layer; `county`, both required) maps a park/reserve/landmark to the county it
  sits in. It has plain CRUD at `/api/v1/tourist-attractions` — writes are
  `ADMIN`-only (`SecurityConfig`), reads open to any authenticated user — and
  exists to power the USSD "Nearest Tourist Attraction" search (see
  [USSD Find Hospital](#ussd-provider-panel-find-hospital)).
  `TouristAttractionService.searchByName(query, limit)` ranks matches: a
  case-insensitive exact name wins outright; else names containing the query
  (name order); else, for queries of 4+ characters, names within
  `max(1, length/4)` edits of the query, closest first. The typo-tolerant step
  uses approximate *substring* distance, so a misspelt partial name such as
  "nakuru natonal" still finds "Lake Nakuru National Park". Matching runs in
  memory over the (short) table, so no database extension (e.g. `pg_trgm`) is
  needed. `county` is free text and is later matched against
  `ServiceProvider.county` with a contains match, so keep the spelling
  consistent between the two.
- A **Visitor** is an insured traveler behind a policy. It carries a
  `policyId` (ID-only reference — one policy may cover many visitors) and a
  denormalized `insurerId` (non-nullable `UUID`, mirroring `Claim.insurerId`),
  resolved from `policy.getInsurerId()` on the already-fetched `Policy` in
  `VisitorServiceImpl.create`/`update` — not client-supplied (absent from
  `VisitorRequest`) and re-resolved fresh on every update in case the
  visitor's `policyId` changes to a policy under a different insurer. This
  denormalization lets visitors be scoped/queried by insurer without joining
  through `policies`, the same rationale as `Claim.insurerId`. Plus the
  passport-based basic KYC attributes captured at onboarding: full name,
  passport number (unique), date of birth, gender, nationality, address,
  email, phone number, date in / date out of the country, marital status,
  reason for travel, underlying condition/prescribed-medicine notes
  (`underlyingConditions`, nullable), a face photo upload (`facePhotoUrl`),
  and next of kin (name + phone) — aligned with the e-portal ("Kenya Cares")
  onboarding data set required by the framework. `Gender` and `MaritalStatus`
  are string-mapped enums. `dateIn`/`dateOut` is where the mandated cover
  period actually gets enforced: `VisitorServiceImpl` fetches the visitor's
  policy and rejects a create/update where `dateOut` is before `dateIn`, or
  where the day span between them is under 1 day (there is no maximum
  travel period) — `IllegalArgumentException` (→ 400) either way. It likewise rejects
  (create and update, `IllegalArgumentException` → 400) a visitor whose `nationality`
  (an ISO 3166-1 alpha-3 code, matched case-insensitively) is `KEN` or an EAC
  partner state (`UGA`, `TZA`, `RWA`, `BDI`, `SSD`, `COD`), since those citizens
  are exempt from the inbound policy. `COG` (Republic of the Congo) is not exempt. `Visitor.getPolicyExpiryDate()`
  is a derived, non-persisted (`@Transient`) property — always `dateIn` plus
  365 days, computed on read rather than stored, so it can never drift from
  `dateIn`. It's exposed on `VisitorResponse` and threaded through
  `PolicyDocumentData`. The certificate's "Cover Period" no longer renders
  dates: it is the fixed text "On arrival (Validity as per ETA)" for every
  policy. `dateOut` remains the visitor's own declared travel end date, used
  for the minimum-period validation above and reporting. It also carries a
  set of nullable border/payment-tracking attributes populated after
  onboarding: `paymentReference`, `premiumAmountPaid` (premium actually paid,
  `numeric(12,2)`, must be ≥ 0 with at most 2 decimals; accepted on
  create/update and returned in the visitor responses), `etaReference` (eTA/authorization
  reference), `portOfEntry`, and `entryTimestamp`/`exitTimestamp` (actual
  border-crossing times, distinct from the declared `dateIn`/`dateOut`
  cover dates). `entryTimestamp`/`exitTimestamp` are set independently via
  `PATCH /api/v1/visitors/by-passport/entry-exit?passportNumber=…`, taking
  a `VisitorEntryExitUpdate` body with exactly one of `entryTimestamp` or
  `exitTimestamp` populated — passing both, or neither, is rejected with
  `IllegalArgumentException` (→ 400), since entry and exit are recorded as
  separate border events. This endpoint is separate from the general
  `update`/`create` flow since these values are typically recorded later,
  by a border-control integration rather than at KYC onboarding.
  `GET /api/v1/visitors/by-insurer?insurerId=…` (authenticated; `insurerId` required, else 400;
  standard `Pageable` params) returns a page of `InsurerVisitorResponse` — `fullName`,
  `passportNumber`, `dateOfBirth`, `gender`, `nationality`, `age`, `dateIn`, `dateOut`,
  `certificateSerialNumber`, `fetchedByInsurer`. Only visitors with `fetchedByInsurer = false` are returned (so every row currently shows `false`). This list is read-only.
  `PATCH /api/v1/visitors/by-passport/fetched-by-insurer?fetchedByInsurer=true|false` with body
  `{"passportNumbers": ["…", …]}` (query param and a non-empty list both required, else 400) sets
  `Visitor.fetchedByInsurer` to the given value (true or false) on every matching visitor and returns
  `{updated: [InsurerVisitorResponse…], notFound: [passportNumber…]}`. Unknown passports do not fail the
  request — they are listed in `notFound`; duplicates in the input are processed once.
  `GET /api/v1/visitors/exempt-nationalities` (public, no auth) returns the exempt
  codes as a sorted plain list (`["BDI","COD","KEN",...]`), read from the same
  `EXEMPT_NATIONALITIES` constant the create/update check uses.
  `GET /api/v1/visitors/distribution-by-insurer` (dashboard) returns
  `[{insurerId, insurerName, totalVisitors}]` — all visitors regardless of status,
  one entry per insurer (zero-visitor insurers included; visitors with a null
  `insurerId` skipped). Backed by `VisitorService.countByInsurer`
  (`VisitorRepository.countVisitorsGroupedByInsurer` + `InsurerRepository.findAll`).
  Optional `month` (1-12) and `year` (defaults to the current year; requires `month`) query
  params restrict the count to visitors registered (`createdDate`, UTC) in that month
  (`countVisitorsGroupedByInsurerCreatedBetween`); invalid values → 400.
  `GET /api/v1/visitors/distribution-by-country` (dashboard) returns
  `[{country, totalVisitors}]` — all visitors regardless of status, grouped by `nationality`
  (ISO alpha-3, trimmed and upper-cased), ordered by country code. Optional `country`
  (case-insensitive) narrows it to one nationality, returning a zero row when it has no
  visitors; optional `month`/`year` behave as on `distribution-by-insurer`. `nationality` is
  encrypted at rest, so `VisitorServiceImpl.countByCountry` loads decrypted nationalities
  (`VisitorRepository.findAllNationalities` / `findNationalitiesCreatedBetween`) and counts in
  memory. Reachable by `KENYA_RE` like the other distributions.
  `GET /api/v1/visitors/distribution-by-age-group` (dashboard) returns
  `[{ageGroup, totalVisitors}]` — all visitors regardless of status, always four
  entries in order: `0-2` (age 0 to under 3), `3-17` (3 to under 18), `18+`, `Unknown`
  (`age` not populated, e.g. rows awaiting `VisitorAgeBackfillRunner`). Age is
  the persisted `Visitor.age` column (age at travel, as at `dateIn`, kept in sync on
  every write), not age as of today. `VisitorServiceImpl.countByAgeGroup` runs a
  grouped count in SQL (`VisitorRepository.countVisitorsGroupedByAge`) and folds the
  per-age counts into the four buckets; null-`age` visitors land in `Unknown`, so the
  buckets sum to the total visitor count.
  `GET /api/v1/visitors/distribution-by-insurer-and-age-group` (dashboard) returns
  `[{insurerId, insurerName, ageGroups:[{ageGroup, totalVisitors}], totalVisitors}]` —
  the two distributions above combined: one entry per insurer (zero-visitor insurers
  included), each with the four age buckets `0-2`, `3-17`, `18+`, `Unknown` in order, all statuses.
  Visitors with a null `insurerId` are skipped; null `age` goes to `Unknown`. Backed by
  `VisitorService.countByInsurerAndAgeGroup`
  (`VisitorRepository.countVisitorsGroupedByInsurerAndAge`), also from the `age`
  column. Optional `month`(+`year`) or inclusive `from`/`to` (ISO dates) restrict it to visitors
  registered (`createdDate`, UTC) in that period — same params/validation as
  `distribution-by-insurer` (`…AndAgeCreatedBetween`); no params = all visitors.
  `GET /api/v1/visitors/trend-by-insurer` (dashboard) returns
  `[{periodStart, periodEnd, insurers:[{insurerId, insurerName, totalVisitors}]}]` — visitors
  registered (`createdDate`, UTC) per insurer in consecutive buckets, oldest first, ending with
  the current one. `period` (`WEEKLY` = last 12 Monday-based weeks, `MONTHLY` = last 12 months,
  `YEARLY` = last 5 years; default `MONTHLY`) sets the bucket size, but buckets that end
  before visitor data started streaming in (`app.visitor-trend.data-start-date`, default
  `2026-10-05`, env `APP_VISITOR_TREND_DATA_START_DATE`) are dropped, so the first bucket is the
  one containing that date (the current bucket is always kept); optional `insurerId` limits
  it to one insurer (unknown id → 404). `INSURER_USER` callers are always scoped to
  their own insurer (resolved from their organization) whatever `insurerId` they pass, and get
  an empty list if their organization has no insurer; other roles may pass any `insurerId`. Every bucket lists every (selected) insurer, zero
  counts included; null-`insurerId` visitors are skipped. Backed by
  `VisitorService.trendByInsurer` (`VisitorRepository.findInsurerRegistrationsCreatedBetween`,
  bucketed in memory). Reachable by `KENYA_RE`.
  `GET /api/v1/visitors` (the paged list) takes an optional `insurerId` query
  param — omitted, it returns all visitors (`VisitorRepository.findAll`);
  provided, it filters to that insurer's visitors
  (`VisitorRepository.findByInsurerId`) using the denormalized `insurerId`
  column directly, the same optional-filter shape as
  `GET /api/v1/organizations?organizationType=…`.
  `GET /api/v1/visitors/{id}` and
  `GET /api/v1/visitors/by-passport?passportNumber=…` return a
  `VisitorDetailResponse` that embeds the visitor's assigned benefits
  (`visitorBenefits`), and `GET /api/v1/visitors/by-policy?policyId=…`
  returns a list of them (one per visitor on the policy) — composed in
  `VisitorController` from `VisitorBenefitService`, which keeps service
  dependencies acyclic. The paged list and create/update endpoints return
  plain `VisitorResponse` rows without benefits.
- A visitor carries a `VisitorStatus` with guarded transitions
  (`canTransitionTo`). A newly created visitor defaults to `ACTIVE`. It is updated via
  `PATCH /api/v1/visitors/{id}/status` or
  `PATCH /api/v1/visitors/by-passport/status?passportNumber=…`, both taking a
  `VisitorStatusUpdate` body; an allowed transition publishes a
  `VisitorStatusChangedEvent`, an invalid one is rejected with `409 Conflict`.
- Visitors are auto-assigned the full benefit catalog on creation:
  `VisitorServiceImpl` publishes an in-process `VisitorCreatedEvent`, which
  `visitorbenefit.VisitorCreatedListener` consumes to create one
  `VisitorBenefit` per global `Benefit` (each snapshotting the catalog
  `limitAmount` and taking the visitor's current status, `ACTIVE` by default). Every status change is mirrored onto the visitor's `VisitorBenefit` rows by `visitorbenefit.VisitorStatusChangedListener`, so activating a visitor activates all of its benefits.
  Each `VisitorBenefit` carries an `expiryDate` (also in `VisitorBenefitResponse`) set to the visitor's `dateIn` plus 90 days (`VisitorBenefit.expiryDateFor`), stamped wherever benefits are created or re-applied (listener, bulk provisioning, backfill, create/update endpoints); migration backfills existing rows.
  Benefit expiry: `VisitorBenefitExpiryJob` (`@Scheduled` daily, `app.visitor-benefit.expiry-job.cron`, default `0 5 0 * * *`; disable with `app.visitor-benefit.expiry-job.enabled=false`) calls `VisitorBenefitService.expireDueBenefits(today)`, which sets any benefit with `expiryDate <= today` to the benefit-only status `EXPIRED` (new `VisitorStatus` value, terminal, no transitions). `DEACTIVATED` benefits are left alone, and `VisitorStatusChangedListener` no longer overwrites `EXPIRED` benefits.
  Expired benefits block new work: `VisitorBenefitExpiryService.assertNotExpired(visitorId, benefitId)` (separate from `VisitorBenefitService` to avoid a cycle with `ClaimService`) throws `IllegalStateException` (409) when the benefit is `CANCELLED`, is `EXPIRED`, or its `expiryDate` has been reached (so it holds before the daily job runs). It is called from preauthorization create/update, claim create and preauthorization-to-claim conversion. Minet imports and offline approvals record events that already happened and are not blocked.
  The listener skips benefits already
  assigned to the visitor, so it is idempotent. Further benefits can still be
  attached explicitly via the `VisitorBenefit` endpoints.
- Visitors created without benefits (e.g. via bulk upload) can be backfilled
  one at a time with `POST /api/v1/visitor-benefits/by-passport?passportNumber=…`
  (`VisitorBenefitService.provisionMissingCatalogBenefitsByPassportNumber`). It
  resolves the visitor through `VisitorService.getEntityByPassportNumber`
  (404 if unknown), creates a `VisitorBenefit` for every catalog benefit the
  visitor does not already hold (catalog `limitAmount`, visitor's status), and
  returns `200` with all of the visitor's benefits. It is idempotent; when at
  least one benefit was created it publishes a `VisitorBenefitAssignedEvent`,
  so an `ACTIVE` visitor who was never emailed gets the activation email.
- A visitor's benefits can be cancelled by passport number with
  `PUT /api/v1/visitor-benefits/cancel-by-passport?passportNumber=…`
  (`VisitorBenefitService.cancelByPassportNumber`). It resolves the visitor
  via `VisitorService.getEntityByPassportNumber` (404 if unknown), sets every
  benefit that is not already `EXPIRED`, `DEACTIVATED` or `CANCELLED` to the
  benefit-only status `CANCELLED` (new `VisitorStatus` value, terminal, no
  transitions, never a manual visitor transition), and returns `200` with all of
  the visitor's benefits. It returns `409` when none could be cancelled.
  `VisitorStatusChangedListener` and the expiry job leave `CANCELLED` benefits
  untouched, and `assertNotExpired` blocks new claims and preauthorizations on them (409).
- A **VisitorBenefit** assigns a global catalog benefit to a visitor. It
  carries `visitorId`, `benefitId`, and its own `limitAmount` — snapshotted
  from the `Benefit` at assignment time unless an explicit limit is supplied —
  so later catalog edits do not alter benefits already assigned to a visitor.
  The referenced benefit only needs to exist (no policy-membership check). A
  visitor may hold each catalog benefit at most once (`visitorId` + `benefitId`
  unique).
  `VisitorBenefitResponse` additionally carries the catalog benefit's
  `benefitName` (resolved through `BenefitService`; `null` if the catalog
  benefit has since been deleted), plus two **transient, computed-on-read**
  fields — `utilizedAmount` and `balance` — so clients can display
  assignments and remaining cover without extra lookups. `utilizedAmount` is
  the sum of `Claim.claimedAmountBase` (USD, the same currency as
  `limitAmount`) across every claim for that `(visitorId, benefitId)` pair,
  regardless of claim status; claims with a null `claimedAmountBase` add
  nothing. `balance` is
  `limitAmount − utilizedAmount` (it can go negative if claims exceed the
  limit). Neither value is persisted — `VisitorBenefitServiceImpl` computes
  them per request via `ClaimService.sumClaimedAmountsByVisitorAndBenefit`
  (the usual "go through the other feature's service, not its repository"
  rule), batched by visitor/benefit ID sets so listing several
  `VisitorBenefit`s costs one grouped `SUM` query, not N. This computation
  only runs where `VisitorBenefit` rows are returned; the plain paginated
  `GET /api/v1/visitors` never embeds `visitorBenefits` at all (see above),
  so it is unaffected regardless of claim volume.
- **Pre-authorization rounds, per-line decisions and INCOMPLETE** (migration
  `V202612011706__preauthorization_enhancement_rounds`): a pre-auth is decided in rounds. Round 1 is the
  original request (its `PreauthorizationEnhancement` + items); each later round is an enhancement.
  - Transitions: `PENDING → APPROVED | PARTIALLY_APPROVED | INCOMPLETE | REJECTED` via
    `POST /{id}/decision` (`ADMIN`, `INSURER_USER`, `CONTACT_CENTER`; 409 unless `PENDING`);
    `INCOMPLETE → PENDING` via `POST /{id}/enhancements` (`PROVIDER_USER` for its own provider's pre-auths;
    `ADMIN` / `CONTACT_CENTER` on a provider's behalf, e.g. the Minet provider portal's shared service account;
    409 unless `INCOMPLETE`; body `PreauthorizationEnhancementRequest` with ≥1 item; 201). `APPROVED` and
    `PARTIALLY_APPROVED` convert to a claim; `INCOMPLETE` does not.
  - Decision: the latest round is the one decided. If it has items, `items` must decide every line exactly
    once (400 otherwise); an `APPROVED` line defaults to its full `amount` and may not exceed it, a `DECLINED`
    line is approved at 0. The round's `approvedAmount` is the sum of approved lines; a round without lines
    uses `approvedAmount` (default: the round's requested amount). The pre-auth's `approvedAmount` is the
    sum over all decided rounds (accumulates); `REJECTED` declines every line of the round and zeroes the
    pre-auth's `approvedAmount`. Declining every line when nothing was approved in earlier rounds forces
    `REJECTED` regardless of the requested status. The decision sets `decidedBy`/`decidedAt` on both the
    pre-auth and the round.
  - Enhancement: adds round `max + 1` whose `requestedAmount` is the sum of its line amounts and adds that
    to the pre-auth's `requestedAmount`; status returns to `PENDING`. A pre-auth with no enhancement rows
    (legacy / offline approval) first gets a synthetic round 1 from its stored request/decision.
  - `PUT /{id}` now replaces only the latest round's lines (earlier rounds are history).
- **Inpatient admission and discharge** (migration `V202612021406__preauthorization_discharge_rounds`, adds
  `is_discharge` and an encrypted `note` to `preauthorization_enhancements`). For `visitType = INPATIENT`, an
  `APPROVED` or `PARTIALLY_APPROVED` decision means the patient is admitted (`PreauthorizationStatus.isAdmitted`):
  - While admitted the provider may add services (`POST /{id}/enhancements` → `PENDING`, decided as usual) and
    documents.
  - `POST /{id}/discharge` (same roles and provider scoping as enhancements; 200) with
    `PreauthorizationDischargeRequest` (`dischargeDate` required, not before `treatmentDate` → 400; optional
    `note`, `medicalServiceId`, `preauthorizationItems` = final services) adds a discharge round
    (`discharge = true`, `note`), adds its lines to `requestedAmount`, sets the pre-auth's `dischargeDate` and moves
    it to `DISCHARGE_REQUESTED`. 409 for outpatient/untyped requests or when not admitted.
  - `POST /{id}/decision` on `DISCHARGE_REQUESTED` accepts only `DISCHARGE_APPROVED` (decides the discharge
    round's lines like any round and accumulates; declining all of them does not force `REJECTED`) or
    `PARTIALLY_APPROVED` = send back (reason required, else 400): the round's lines are declined, `dischargeDate`
    is cleared and earlier approvals stay; the provider can add more and request discharge again.
  - Conversion: an inpatient pre-auth converts to a claim only from `DISCHARGE_APPROVED`; outpatient/untyped
    still from `APPROVED`/`PARTIALLY_APPROVED`. `DISCHARGE_APPROVED` counts as approved on the dashboard and in
    the by-insurer / top-provider distributions.
  - Legacy rows: `V202612021950__legacy_inpatient_preauths_discharged.sql` moves inpatient pre-auths that
    were `APPROVED`/`PARTIALLY_APPROVED` before the discharge journey to `DISCHARGE_APPROVED` (they were final
    approvals under the old flow), so they stay convertible. One-time; new approvals use request/approve.
  - `PreauthorizationEnhancementResponse` gains `discharge` and `note`.
  - `PreauthorizationResponse.enhancements` lists rounds oldest first, each with its items (decision,
    approvedAmount, decisionComment, roundNumber); `preauthorizationItems` stays as all lines flattened.
  - Migration: drops the one-enhancement-per-preauth unique constraint, adds `round_number` (existing rows =
    1, unique with `preauthorization_id`) and round decision columns, per-line decision columns on
    `preauthorization_items`, and back-fills round 1's decision from already-decided pre-auths.
- **Pre-authorization list filters**: `GET /api/v1/preauthorizations` binds
  `PreauthorizationSearchCriteria` (all optional: `status`, `q`, `dateFrom`/`dateTo` on created date,
  `insurerId` (legacy) + `insurerIds`, `serviceProviderIds`, `passportNumber` (exact, via the passport blind
  index; unknown passport → empty result); default sort `createdDate,desc`). `q` matches
  passport number (exact), ICD-11 code/title, or a pre-auth id — visitor names are encrypted and not
  searchable. Insurer users are pinned to their own insurer (insurer filters ignored), provider users to
  their own provider. `GET /summary` → `PreauthorizationListSummary {total, countsByStatus (every status),
  totalRequestedAmount, totalApprovedAmount}` over the same filters minus `status`. `GET /export/csv` →
  the filtered list as CSV (newest first, ≤10,000 rows, UTF-8 BOM, formula-injection-safe).
- **Offline-approvals Excel upload**: `POST /api/v1/preauthorizations/upload` (`ADMIN`,
  `CONTACT_CENTER`; multipart `file`, `.xlsx`) imports already-approved pre-authorizations.
  `PreauthorizationExcelParser` reads the `preauth-upload` sheet (else the first sheet), matching
  headers `PASSPORT NO.`, `NAME OF PROVIDER`, `BENEFIT`, `VISIT TYPE`, `DATE OF TREATMENT`,
  `DATE OF DISCHARGE`, `AMOUNT` case-insensitively; rows with no passport/provider/benefit (totals)
  are ignored. Per row, `PreauthorizationUploadServiceImpl` resolves the visitor by passport (its
  policy gives `policyId`/`insurerId`), the provider and benefit by normalised name (exact, else a
  single unambiguous containment match), the amount (must be positive), `visitType` (blank → null)
  and the two dates (ISO, `d/M/yyyy`, then `M/d/yyyy`; blank/`TBA`/`TBD` → null), then calls
  `PreauthorizationService.createOfflineApproval` in its own transaction. The result is an
  `APPROVED` pre-authorization with `approvedAmount = requestedAmount`, `decisionReason`
  "Offline approval (bulk upload)", no `icd11CodeId` (now nullable on the entity — the column
  already was) and no enhancement/items; no `PREAUTHORIZATION_DECIDED` event is published. Failing
  rows (unknown passport/provider/benefit, bad amount/date/visit type, inactive policy, or a duplicate
  of an existing pre-auth with the same visitor + provider + benefit + `treatmentDate` + amount) are
  skipped and reported in `PreauthorizationUploadResponse.rows` (`excelRowNumber`, `status`,
  `preauthorizationId`, `errorMessage`); the valid rows are still created. `treatmentDate` /
  `dischargeDate` are new nullable `Preauthorization` columns returned on `PreauthorizationResponse`
  (not accepted on `PreauthorizationRequest`).
- **Update a pre-authorization**: `PUT /api/v1/preauthorizations/{id}` (`ADMIN`, `PROVIDER_USER`,
  `CONTACT_CENTER`) takes a `PreauthorizationUpdateRequest`: the create fields (`policyId`, `visitorId`,
  `benefitId`, `serviceProviderId`, `requestedAmount` required; `icd11CodeId` (nullable, only validated when present), `medicalServiceId`,
  `serviceDescription`, `preauthorizationItems`, `visitType` optional) which fully replace the details,
  re-running create's validations (active policy, visitor, ICD-11 code if given, benefit, provider, medical service);
  `insurerId` is re-derived from the policy. It also accepts the optional fields `approvedAmount`
  (≤ `requestedAmount`, else `IllegalArgumentException` → 400), `exchangeRate`, `approvedAmountInDollars`,
  `status`, `decisionReason`, `decidedBy`, `decidedAt`, `convertedToClaim`, `treatmentDate`, `dischargeDate`;
  an omitted (null) optional field leaves the stored value untouched. If `approvedAmountInDollars` is omitted
  but `approvedAmount` or `exchangeRate` is sent, it is recomputed (`approvedAmount * exchangeRate`).
  `status` is set directly (no transition checks, no event published) and updates are allowed in any status.
  `decidedBy`/`decidedAt` are stored in nullable `preauthorizations.decided_by` / `decided_at` (migration
  `V202610291726`); when null the response still falls back to `updatedBy`/`updatedDate` for decided rows.
  Read-only/derived response fields (`id`, names, codes, `insurerId`, `createdDate`, `updatedDate`) are not
  accepted. The enhancement is updated in place (created if a legacy row has none) and its line items are
  soft-deleted and re-saved. `PROVIDER_USER` is limited to its own provider's pre-auths (same visibility
  check as `GET /{id}`, 403).
- **Pre-authorization `exchangeRate`**: nullable `preauthorizations.exchange_rate` (`numeric(12,6)`,
  migration `V202610291343`), returned on `PreauthorizationResponse` (not accepted on the request).
  Snapshotted once at creation — in both `create` and `createOfflineApproval` — from
  `CurrencyConversionService.getExchangeRate("KES", "USD")`. If the rate service is unavailable
  (`ExchangeRateUnavailableException`) the pre-authorization is still saved with `exchangeRate = null`.
  Rows that existed before the column was added were backfilled with `0.007702` (including soft-deleted rows).
- **Pre-authorization `approvedAmountInDollars`**: nullable `preauthorizations.approved_amount_in_dollars`
  (`numeric(15,2)`, migration `V202610291444`), returned on `PreauthorizationResponse`. Derived as
  `approvedAmount * exchangeRate` (HALF_UP, 2dp) whenever `approvedAmount` is set — on `decide` (approve or
  reject → 0) and on `createOfflineApproval`. Null while pending or when no `exchangeRate` was captured.
  The migration backfills existing rows that have both values (including soft-deleted rows).
- **Pre-authorizations dashboard** (`GET /api/v1/preauthorizations/dashboard/...`, all take optional
  ISO `dateFrom`/`dateTo` on `createdDate`, inclusive, UTC; readable by `ADMIN`, `INSURER_USER`,
  `PROVIDER_USER`, `CONTACT_CENTER` and the read-only `KENYA_RE`, matched ahead of the general
  `/preauthorizations/**` rule in `SecurityConfig`). Insurer/provider users are pinned to their own
  entity (an unresolvable one yields empty/zero), same as the claims dashboard:
  - `/summary` → `PreauthorizationDashboardSummary` `{totalPreauthorizations, approved, rejected,
    partiallyApproved}` (total counts every status incl. `PENDING`/`EXPIRED`).
  - `/by-insurer` → `InsurerPreauthorizationDistribution` `{insurerId, insurerName, preauthorizationCount,
    approvedAmount}` over `APPROVED` + `PARTIALLY_APPROVED`; every in-scope insurer is listed, including
    those with none. `approvedAmount` sums `approvedAmount` in the stored (KES) currency — pre-authorizations
    have no USD snapshot.
  - `/top-service-providers` → `ServiceProviderPreauthorizationDistribution` (same fields, by provider),
    top `limit` (default 10, must be ≥ 1) by count with ties broken by approved amount; providers with none
    are dropped.
  - `/by-country` → `CountryPreauthorizationTotal` `{country, preauthorizationCount, requestedAmount,
    approvedAmount}` per visitor nationality (ISO alpha-3, upper-cased; `UNKNOWN` when the visitor has none),
    ordered by country code; only countries with at least one pre-authorization are listed. Also takes an
    optional `status` (default: every status). Amounts are in the stored (KES) currency. Nationality is
    encrypted at rest, so `PreauthorizationRepository.summarizeByVisitor` groups per visitor in SQL and the
    service rolls up to countries in memory via `VisitorService.nationalitiesByIds`.
- A **Preauthorization** is raised by a `PROVIDER_USER` before rendering a
  service and is decided by an `INSURER_USER` (or a admin agent). A
  `CONTACT_CENTER` user may also both raise (`POST /api/v1/preauthorizations`)
  and decide (`POST /api/v1/preauthorizations/{id}/decision`) on a caller's
  behalf; delete stays `ADMIN`-only. There is no check stopping the same
  contact-center user from deciding a pre-auth they raised. It also
  carries an optional `visitType` (`OUTPATIENT` / `INPATIENT`, nullable; on
  `PreauthorizationRequest`/`Response`, copied to the claim on conversion) and a denormalized `insurerId` (non-nullable `UUID`, same rationale and
  pattern as `Visitor.insurerId`/`Claim.insurerId`), resolved from
  `policy.getInsurerId()` on the `Policy` already fetched by
  `validatePolicyActive` in `PreauthorizationServiceImpl.create` — not
  client-supplied (absent from `PreauthorizationRequest`) and exposed on
  `PreauthorizationResponse`. There is no `update` endpoint for
  `Preauthorization`, so unlike `Visitor.insurerId` it is only ever resolved
  once, at create time. `GET /api/v1/preauthorizations` takes an optional
  `insurerId` query param, the same optional-filter shape as
  `GET /api/v1/visitors?insurerId=…`/`GET /api/v1/organizations?organizationType=…`
  — applied inside `PreauthorizationServiceImpl.findScoped` alongside the
  existing `PROVIDER_USER` auto-scoping (a `PROVIDER_USER` is always
  restricted to their own `serviceProviderId`; supplying `insurerId` narrows
  that further via `findAllByServiceProviderIdAndInsurerId` rather than
  bypassing the scope; an `INSURER_USER` is always restricted to their own
  insurer via `findAllByInsurerId` — the param is ignored, no linked insurer →
  empty page; any other role filters the full table via
  `findAllByInsurerId`).
  `GET /api/v1/preauthorizations/{id}` applies the same
  row scoping: an `INSURER_USER`/`PROVIDER_USER` reading another insurer's /
  service provider's pre-auth gets `AccessDeniedException` (403). Create
  requires the diagnosis (`icd11CodeId`, validated via `Icd11CodeService`),
  the patient (`visitorId`, validated via `VisitorService`, existence only —
  not checked against the request's `policyId`), the accessed hospital
  (`serviceProviderId`, validated via `ServiceProviderService`), the services
  rendered (`serviceDescription`), the utilised `benefitId`, and
  `requestedAmount`. On `decide`, the approver and decision time are not
  separate columns — they reuse `BaseEntity`'s existing `updatedBy`/`updatedDate`
  audit columns (already populated by `AuditorAware` on every save) and are
  surfaced in `PreauthorizationResponse` as `decidedBy`/`decidedAt`, `null`
  while the request is still `PENDING`. `PreauthorizationResponse` also
  resolves display names for every referenced ID — `visitorName`/`passportNumber`,
  `icd11Code`/`icd11Title`, `benefitName`,
  `serviceProviderName` — via the respective feature services, so API
  consumers never have to display a raw UUID.

  Optionally, the same create call also carries a `medicalServiceId`
  (validated via `MedicalServiceService`) and a list of
  `preauthorizationItems` (description, quantity, unitPrice, amount,
  serviceDate) — an itemized billing breakdown. Under the hood these live on
  a separate `PreauthorizationEnhancement` row (exactly one per
  `Preauthorization`, unique-constrained on `preauthorizationId`), not on
  `Preauthorization` itself — mirroring why `Invoice` is separate from
  `Claim` (a claim can carry multiple invoices, each with its own header),
  except a preauth has exactly one enhancement, created/read transparently
  through the same `POST`/`GET /api/v1/preauthorizations` endpoints —
  **there is no separate enhancement endpoint**, `PreauthorizationServiceImpl`
  creates the `Preauthorization` + `PreauthorizationEnhancement` + its items
  together in one transaction, and `enrich()` folds the enhancement's
  `medicalServiceName`/`preauthorizationItems` back into
  `PreauthorizationResponse` on every read. Neither `PreauthorizationEnhancement`
  nor `PreauthorizationItem` is a JPA relation — both carry a plain
  `preauthorizationId`/`enhancementId` UUID column and are loaded via
  repository queries (`findByPreauthorizationId` /
  `findAllByEnhancementId`), the same ID-only convention `VisitorBenefit`
  uses for `Visitor`. The enhancement has no status of its own — it isn't
  decided independently; its approval state is read off the parent
  `Preauthorization.status`. `requestedAmount` (on both `Preauthorization`
  and the enhancement) stays independent of the items — no cross-validation
  that it equals their sum (same as `Invoice.totalAmount` vs. `invoiceItems`
  today). A preauth with no enhancement (legacy rows, or simply never
  itemized) returns `medicalServiceId`/`medicalServiceName` as `null` and
  `preauthorizationItems` as an empty list.
- A **Claim** is the request for payment. It is either provider-submitted
  against an approved pre-authorization, or customer-submitted for
  reimbursement (no pre-authorization). Decisions are made by the insurer;
  `PAID` is the terminal status. Since the augmentation, a claim may also
  carry a `visitorId` (must belong to the claim's policy), a `prescription`,
  an optional `visitType` (`OUTPATIENT` / `INPATIENT`, nullable, accepted on
  `ClaimRequest` and returned on `ClaimResponse`; copied from the pre-auth on conversion),
  and four UUID sets — `diagnosisIds` (ICD-11 codes, required unless
  auto-populated from a preauthorization), `procedureIds` (procedure catalog,
  always required), `invoiceIds` (validated through `InvoiceService`), and
  `documentIds` (a legacy placeholder persisted in the `claim_documents` join
  table; uploads now go through the `document` feature — see
  [Claim & Pre-authorization Documents](#claim--pre-authorization-documents) —
  which does not populate it). When a claim is created with a `preauthorizationId` and no
  `diagnosisIds` are supplied, the diagnosis is auto-populated from the
  preauthorization's `icd11CodeId`. `procedureIds` are always required on
  `POST /api/v1/claims` — the preauthorization feature does not carry
  procedure references.
- **Filtered list**: `GET /api/v1/claims` takes optional query params bound to
  `ClaimSearchCriteria` plus standard `page`/`size`/`sort` (default `createdDate,desc`;
  the admin UI also sorts by `claimedAmountBase`). Filters AND together:
  `status`; `q` (see below); `dateFrom`/`dateTo` (inclusive, submitted date in UTC);
  `benefitIds`; `serviceProviderIds` OR `providerUnlinked=true` (no provider);
  `insurerIds`; `minAmountBase`/`maxAmountBase` (inclusive, USD); `sentToMinet`;
  `flags` (`ClaimAttentionFlag`, any-of: `OUTSIDE_STAY` — submitted before the
  visitor's `dateIn` or after `dateOut`; `NO_PREAUTH` — `preauthorizationId` null;
  `INVOICE_MISMATCH` — has invoices whose `totalAmount` sum ≠ `claimedAmount`).
  List params take repeated or comma-separated values; an unknown enum value is a 400.
  `q` is resolved to ids through the owning services (`InvoiceService.findClaimIdsByInvoiceNumber`
  — contains, case-insensitive; `VisitorService.findIdByPassportNumber` — exact, via the
  passport blind index; `Icd11CodeService.search` — code/title contains; or a claim id
  UUID) and matches any of them. Visitor **names cannot be searched**: `fullName` is
  encrypted at rest. Predicates live in `ClaimSpecifications`; `ClaimRepository` is a
  `JpaSpecificationExecutor`. `OUTSIDE_STAY` and `INVOICE_MISMATCH` are read-only
  correlated subqueries on `Visitor`/`Invoice` — a deliberate exception to "cross-feature
  only via services", because the flags must filter and count in SQL.
- **List summary**: `GET /api/v1/claims/summary` (same params, `status` ignored) →
  `ClaimListSummary { total, countsByStatus (every ClaimStatus, 0 when none),
  awaitingDecision (OPEN + SUBMITTED + UNDER_REVIEW), totalValueBase (sum of
  claimedAmountBase over all matches, USD), needsAttention (awaiting claims with any
  flag), notSentToMinet }`. Aggregates run in `ClaimRepositoryCustomImpl`
  (Criteria group-by/sum over the same `Specification`).
- **Excel export**: `GET /api/v1/claims/export/excel` (`ADMIN` only, enforced by
  `@PreAuthorize`; optional filters `status`, `insurerId`, `dateFrom`, `dateTo` —
  ISO dates, inclusive, matched on `createdDate`, UTC). `ClaimServiceImpl.listForExport`
  emits **exactly one row per claim** (a claim is never repeated). A claim's invoices are
  collapsed: Invoice Amount is the **sum of the claim's invoice `totalAmount`s** (blank when
  it has no invoices); Invoice Number, Service and department are the distinct values joined
  with `; `; Visit Date is the earliest invoice-item `serviceDate`. References are
  resolved via `VisitorService`/`ServiceProviderService`/`BenefitService`/`Icd11CodeService`/
  `InvoiceService`/`MedicalServiceService` (each id looked up once per export) and
  `ClaimExcelWriter` returns `claims.xlsx` with columns: Provider, Provider ID
  (`serviceProviderId` UUID), Benefit, Passport No, ClaimDate (`createdDate`), Visit Type,
  Diagnosis code / Diagnosis description (all diagnoses joined with `; `), Visit Date,
  AmountClaimed (`claimedAmount`, claim currency), Invoice Number, Invoice Date (**the claim
  date**, not the invoice `issueDate`), Invoice Amount, Service, department, claim amount USD
  (`claimedAmountBase`), Exchange Rate (claim `exchangeRate`), Status (claim status name, e.g. `APPROVED`,
  `PARTIALLY_APPROVED`, `REJECTED`, `PAID`; last column). All date columns are formatted
  `dd-MM-yyyy` (claim instants rendered in UTC, matching the date filters).
- **Pre-auth → claim conversion**: `POST /api/v1/claims/from-preauthorization/{preauthorizationId}`
  (`ADMIN`, `CONTACT_CENTER`, `PROVIDER_USER` — a provider only for its own facility's
  pre-auths, 404 otherwise; body `ConvertPreauthorizationRequest` — a non-empty `invoices`
  list (`ConvertInvoiceRequest`: `invoiceNumber` and a non-empty `invoiceItems` list
  (`InvoiceItemRequest`) required, `issueDate` optional; invoice numbers must be unique within
  the request, compared trimmed and case-insensitively, 400 otherwise),
  `visitType` optional — `OUTPATIENT`/`INPATIENT`, overrides the pre-auth's visit type when given).
  Hospital service lines are captured here, not at pre-auth creation (pre-auths are
  raised with just a manually entered `requestedAmount`; `preauthorizationItems` stays
  optional for older clients). `ClaimServiceImpl.createFromPreauthorization`
  reads the pre-auth via `PreauthorizationService.getById` and, in one transaction:
  creates an `OPEN` claim copying `policyId`, `insurerId`, `visitorId`, `benefitId`,
  `serviceProviderId`, `serviceDescription` → `description`, `visitType` (unless the request supplies one; `OUTPATIENT` when neither has one),
  `icd11CodeId` → `diagnosisIds`, with `claimedAmount` = sum of all line amounts across all
  invoices, **without** requiring `procedureIds`; raises one `Invoice` (claim currency) per
  requested invoice with its own lines and `totalAmount` (a line without `medicalServiceId` is
  tagged with the pre-auth's); then sets the pre-auth's
  `convertedToClaim`. 400 if the combined line total exceeds `approvedAmount` (fallback
  `requestedAmount`); 409 unless the pre-auth is `APPROVED` or `PARTIALLY_APPROVED` (approved for less than requested;
  `PreauthorizationStatus.isConvertibleToClaim` — `INCOMPLETE` is not convertible) — or, for an `INPATIENT`
  pre-auth, `DISCHARGE_APPROVED` (an admitted stay converts only after discharge) — and not already converted.
  `markPreAuthorizationConvertedToClaim` applies the same rule. After that it publishes
  `PreauthorizationConvertedToClaimEvent(claimId, preauthorizationId)`; the Minet claim sync
  (see *Minet Visitor Sync* → *Claim sync*) listens for it after commit. `Claim.sentToMinet`
  (`claims.sent_to_minet`, default false) and `ClaimResponse.sentToMinet` show whether Minet has the claim.
  Minet's response **body** decides success: `sent_to_minet` is set only when it contains `"success": true`
  (an HTTP 200 with `success: false` is a failure; its `message` is surfaced in the error).
  The Minet claim payload carries invoices only as an `invoices` array (one `{invoiceNumber, invoiceDate, invoiceAmount, currency}`
  per invoice, even for a single invoice) and each entry also carries `service: "Grouped Service"` and
  `department: "Grouped Department"`; there are no flat invoice, service or department fields.
  Existing invoices can only be attached to a claim whose
  status is `OPEN` via `PUT /api/v1/claims/{id}/invoice` (`AttachInvoiceRequest`); attaching
  transitions the claim to `SUBMITTED` and syncs both the `claim_invoices` join table
  and the `invoices.claim_id` FK on the Invoice entity. Attaching to any other status returns
  409 Conflict (`IllegalStateException`).
  **Editing a claim.** A claim is editable while `ClaimStatus.isEditable()` — `OPEN`,
  `AWAITING_MORE_INFORMATION` or `SUBMITTED`; from `UNDER_REVIEW` onwards it is locked.
  While editable:
  - `PUT /api/v1/claims/{id}` (`ClaimUpdateRequest`; ADMIN, CONTACT_CENTER, PROVIDER_USER —
    provider users only on their own provider's claims) replaces `description`, `prescription`,
    `diagnosisIds` (required, non-empty), `procedureIds` (optional) and `visitType` (kept when null).
    Optional `serviceProviderId` moves the claim to another (existing, else 404) provider —
    ADMIN or CONTACT_CENTER only (403 otherwise; a provider user resending their own provider
    is a no-op); null keeps the current one. A linked pre-authorization moves with the claim
    (`PreauthorizationService.reassignServiceProvider`, same transaction) so the new provider can
    still read it and reports stay consistent; the link itself is unchanged.
    Policy, visitor, benefit and amount are not editable here. Locked claim → 409.
  - `POST /api/v1/invoices` rejects duplicates with 409: another non-deleted invoice with the same
    `invoiceNumber` (case-insensitive) and `totalAmount` on a claim with the same service provider,
    benefit and visitor (one visitor per passport number). These fields live on the claim, so
    `InvoiceServiceImpl` asks `ClaimService.findIdsWithSameProviderBenefitAndVisitor(claimId)`
    (injected `@Lazy` — `ClaimServiceImpl` depends on `InvoiceService`) and queries
    `InvoiceRepository.existsDuplicate`. Skipped when `invoiceNumber` is blank. Not applied on update.
  - Invoices may be created, updated or deleted (`/api/v1/invoices`). `InvoiceServiceImpl`
    publishes an in-process `InvoiceChangedEvent(claimId)` — for both the old and new claim when
    an invoice moves — and `ClaimServiceImpl.onInvoiceChanged` handles it synchronously inside
    the invoice transaction: it throws `IllegalStateException` (409, invoice change rolled back)
    when the claim is locked, otherwise re-totals the claim. `claimedAmount` becomes the sum of
    the claim's invoice `totalAmount`s (invoices in another currency converted via their base
    total and the claim's rate), `claimedAmountBase` the sum of their `baseTotalAmount`s. No cap
    against the pre-authorized amount is applied on edits. A claim left with no invoices keeps
    its last amount.
  - Documents may be uploaded/deleted (same `isEditable()` rule).
  The claim's `insurerId` is **not** accepted
  on the request: it is derived server-side from the policy's single
  `insurerId`. `ClaimResponse` embeds the full
  `visitor`, `insurer`, `invoices`, `diagnoses` and `procedures` objects —
  `diagnoses` resolved through `Icd11CodeService`, `procedures` through
  `ProcedureService`, `invoices` read from `invoices.claim_id` FK (source of
  truth) — alongside the raw IDs, so consumers never have to display a raw
  UUID. A referenced diagnosis or
  procedure that is no longer in its catalog is omitted from the response with
  a logged warning (stale references never fail the claim read, but are now
  visible in logs for debugging).
- **Currency (base-equivalent) snapshotting.** Frontend amounts arrive in KES
  and are stored raw and unmodified. At every save the claim also persists a
  USD base equivalent of the claimed amount (`claimedAmountBase`), the
  `exchangeRate` used, `baseCurrency` (`USD`) and an `fxRateDate` timestamp —
  the rate snapshot at the time of saving, fetched once per currency pair and
  cached for 24 hours via `common/service/CurrencyConversionService` (an
  ExchangeRate-API `RestClient`, `@Cacheable("fxRates")` Caffeine cache). If
  the claim has invoices attached, `claimedAmountBase` aggregates the USD base
  totals of those invoices; otherwise it is the raw KES `claimedAmount`
  multiplied by the spot KES→USD rate (2-dp, `HALF_UP`). Rates are never
  recomputed against the live endpoint for historical rows; a failure to reach
  the API surfaces as `ExchangeRateUnavailableException` → 503. The approved
  amount gets a USD snapshot too (`approvedAmountBase`, migration
  `V202610281154__claim_approved_amount_base.sql`): `approvedAmount ×
  claimedAmountBase / claimedAmount` (2-dp, `HALF_UP`), set on every decision
  (`0` when `REJECTED`) and recomputed whenever `applyBaseConversion` runs, so it
  never drifts from the claimed base. The ratio is used instead of `exchangeRate`
  because with invoices attached `claimedAmountBase` is the sum of invoice base
  totals. `null` until the claim is decided; legacy rows are backfilled from their
  (rate 1.0) claimed base, so they are approximate.
- **Claims dashboard** (all `GET`, optional filters `status`, `dateFrom`, `dateTo` —
  ISO dates, inclusive, matched on `createdDate`, UTC; invalid values → 400):
  - `GET /api/v1/claims/dashboard/summary` → `{ totalClaims, totalApprovedAmountUsd }`
  - `GET /api/v1/claims/dashboard/by-insurer` → `[ { insurerId, insurerName, claimCount, approvedAmountUsd } ]`
  - `GET /api/v1/claims/dashboard/by-service-provider` →
    `[ { serviceProviderId, serviceProviderName, claimCount, approvedAmountUsd } ]`;
    optional `limit` (≥ 1, else 400) returns only the top providers by `claimCount`
    (ties broken by `approvedAmountUsd`), e.g. `limit=10` for "Claims by Service Provider";
    in that mode providers with no claims and the `Unknown` row are dropped
  - `GET /api/v1/claims/dashboard/diagnoses` (only `dateFrom`/`dateTo`, no `status`) →
    `[ { diagnosisId, code, title, claimCount, percentage } ]` per ICD-11 diagnosis, most frequent first
    (ties by code); `percentage` (0-100, 2 dp) is the share of all diagnosis occurrences. A claim with several
    diagnoses counts once under each, so counts can exceed `totalClaims`. Only diagnoses with at least one claim
    are listed; an id with no ICD-11 row gets `title` `Unknown` and a `null` code.
  - `GET /api/v1/claims/dashboard/diagnoses/by-country` (same filters) →
    `[ { country, totalDiagnoses, diagnoses: [ <same rows as above, percentage relative to the country> ] } ]`
    per visitor nationality (ISO alpha-3, upper-cased; `UNKNOWN` when the visitor is missing or has none),
    ordered by country code. Nationality is encrypted at rest, so
    `ClaimRepository.countByVisitorAndDiagnosis` groups per visitor and diagnosis in SQL and the service rolls up
    to countries in memory via `VisitorService.nationalitiesByIds`; titles come from `Icd11CodeService.getByIds`.

  The USD total is `COALESCE(SUM(approvedAmountBase), 0)` over the filtered claims
  (undecided claims count towards `totalClaims` but add `0`). Distributions list every
  insurer / service provider (via `InsurerService.listAll` /
  `ServiceProviderService.listAll`), including those with zero claims, plus a trailing
  `Unknown` row (`null` id) for claims whose `insurerId` / `serviceProviderId` is null, so
  the rows add up to the summary. Scoping mirrors the claim list: `INSURER_USER` is pinned
  to their insurer and `PROVIDER_USER` to their service provider (so each sees only their
  own row and totals); a user whose entity cannot be resolved gets an empty/zero result, never
  unscoped data. `ADMIN`, `CONTACT_CENTER` and `KENYA_RE` see everything. `KENYA_RE`
  is allowed these three paths only; the rest of `/api/v1/claims/**` stays closed to it.
- An **Invoice** is a supporting document for a claim, referenced by ID only.
  It is created through its own feature (`POST /api/v1/invoices`) and a claim
  attaches already-existing invoices by UUID. Each line item (`InvoiceItem`) optionally references
  a `MedicalService` by ID (`medicalServiceId`, validated through
  `MedicalServiceService` on create/update); `InvoiceItemResponse` resolves that
  ID to `medicalServiceName` (the "resolve the display name, don't nest the
  entity" shape). `Invoice` embeds its line items as a child aggregate
  (`invoice_items`, a bidirectional `@OneToMany`/`@ManyToOne` owned on the
  item side so the `invoice_id` FK is set on insert — the schema column is
  `NOT NULL`). Like claims, invoices snapshot the KES→USD rate at save time:
  the raw KES `totalAmount` and item `unitPrice`/`amount` are kept, and the
  USD base values (`baseTotalAmount`, item `baseUnitPrice`/`baseAmount`,
  `exchangeRate`, `baseCurrency`, `fxRateDate`) are derived from the same
  cached `CurrencyConversionService` on every create/update.
- Cross-feature references are **ID columns only** (the same rule as
  `User.organizationId`): the `claim` feature calls `PolicyService` and
  `BenefitService`, never their repositories, and no JPA relations cross
  package boundaries. Likewise the `invoice` feature calls
  `MedicalServiceService` (never its repository) to validate and resolve the
  medical service reference.

## Procedures (Catalogue & Excel Upload)

The `procedure` feature is a catalogue of service items (e.g. `Nebulization`,
`Lumbar Puncture`) scoped to a department. It is independent of the insurance
flow above.

- A **Procedure** carries a generated `procedureCode`, a display `name`, an
  internal `normalizedName` (never exposed), an optional `description`, a
  `departmentPublicId` (ID-only reference — **no** JPA relationship to the
  department feature), an `active` flag and a nullable `uploadBatchPublicId`
  (set on rows created by Excel import). The entity's UUID `id` is its public id.
- **Codes** come from a dedicated Postgres sequence (`procedure_code_seq`, via
  `ProcedureRepository.nextProcedureCodeValue()`), formatted `PRC-0001` by
  `ProcedureCodeGenerator`. The same generator serves manual creation and Excel
  import; codes are never derived from a count/`MAX+1`, never editable, never
  reused (gaps are fine). Uniqueness is enforced by `uq_procedures_code`.
- **Name cleaning/normalization** lives in `ProcedureNameNormalizer` and is shared
  by manual create, update, Excel validation and Excel import: trim, collapse
  whitespace, replace non-breaking spaces, strip control/format characters; the
  cleaned value is the display name and its upper-cased form the normalized name.
  Medical terminology is never altered.
- **Duplicate rule**: unique on `departmentPublicId + normalizedName`, enforced in
  the application and by a partial unique index (`where deleted = false`). An
  active match is rejected (`409`); an inactive match is rejected advising
  reactivation. Activation re-checks for an active conflict first.
- **Department validation** goes through the `department.DepartmentService`
  interface (`getEntityById(UUID)`), which throws `ResourceNotFoundException`
  (`404`) for an unknown department id — no repository reach-across. The
  Department entity has no active flag, so validation is existence-only.
- **Endpoints**: CRUD + search/filter (`GET /api/v1/procedures?search=&departmentPublicId=&active=`,
  paged/sortable), `PATCH /{id}/activate`, `PATCH /{id}/deactivate` (no hard
  delete in normal operation).

Bulk creation is a synchronous two-stage Excel flow under
`/api/v1/procedures/uploads` (`procedure.upload`):

- The **department is chosen per row, inside the file**. The template is
  `Procedure Name*` | `Department*` | `Description`. Each row's department **name**
  is resolved to a department id **case-insensitively and trimmed**, in one bulk
  query for the whole file (`DepartmentService.idsByName`). A blank department cell
  fails the row (`DEPARTMENT_REQUIRED`); an unmatched name fails the row
  (`DEPARTMENT_NOT_FOUND`) — departments are never auto-created. In-file and DB
  duplicate detection is keyed by **department + normalized name**, so the same
  name under two departments is not a duplicate.
- **Validate** (`POST /upload`, multipart `file` only) reads the whole workbook once
  (`ProcedureExcelParser`, preserving real Excel row numbers, formulas never
  evaluated), detects in-file duplicates via in-memory maps, bulk-loads existing
  matches with one query, classifies each row (`VALID` / `SKIPPED` (already
  exists) / `FAILED` (name required, too long, duplicate-in-file, inactive
  exists)), persists a `ProcedureUpload` + `ProcedureUploadRow` rows, and returns
  a summary. No procedures are created.
- **Import** (`POST /upload/{uploadPublicId}/import`) is guarded against repeat/parallel
  runs by status transitions (`RECEIVED → VALIDATING → READY_FOR_IMPORT →
  PROCESSING → COMPLETED[/_WITH_ERRORS]/FAILED`), re-checks duplicates immediately
  before saving, generates a code per new procedure, sets the upload-batch id,
  and persists in batches (`hibernate.jdbc.batch_size`). A late uniqueness race
  surfaces as a `409`.
- **Downloads**: `GET /upload/download` (cached static template bytes) and
  `GET /upload/{uploadPublicId}/errors` (failed/skipped rows only, with a Department column), both
  streamed as `.xlsx` attachments with the correct content type.
- Operational limits (`procedure.upload.*` → `ProcedureUploadProperties`): max
  file size, max rows, batch size, max name length. Background/`@Async` +
  streaming (SXSSF) processing for very large files is intentionally deferred.

## Users, Roles & Organizations

A single `User` entity serves everyone — admin staff, insurer staff, and
service provider staff. Users are distinguished by role, not by separate
entities:

- `User.role` is a single `Role` enum column (`ADMIN`, `INSURER_USER`,
  `PROVIDER_USER`, `CONTACT_CENTER`, `KENYA_RE`) — a user has exactly one role, mapped to a single Spring
  Security authority. `CONTACT_CENTER` is Minet-internal staff: like `ADMIN`
  they belong to the Minet admin organization and have no insurer/provider
  scoping (`insurerId`/`serviceProviderId` are `null`); it can list visitors
  (`GET /api/v1/visitors`), list insurers (`GET /api/v1/insurers`, paged only —
  the rest of `/insurers/**` stays ADMIN-only), list service providers
  (`GET /api/v1/service-providers`, paged only — the rest of
  `/service-providers/**` stays ADMIN/PROVIDER_USER) and resend activation emails
  (`POST /api/v1/visitors/by-passport/resend-activation-email`). The JWT carries it as a single `role` claim
  (`JwtTokenProvider.CLAIM_ROLE`); `AuthenticatedUser.role` is a single
  `String`, not a set.
- `KENYA_RE` is the Kenya Re (reinsurer) role, belonging to an organization of
  type `REINSURER` (no `Insurer`/`ServiceProvider` is provisioned; `insurerId`/
  `serviceProviderId` are `null`). It is **read-only reporting**: `SecurityConfig`
  allows it `GET /api/v1/reports/**`, the three `GET /api/v1/visitors/distribution-by-*`
  dashboard endpoints, `GET /api/v1/visitors/trend-by-insurer`, the three `GET /api/v1/claims/dashboard/**` endpoints and the paged
  `GET /api/v1/insurers` only; every other endpoint that is not
  already role-restricted is closed to it via the final `anyRequest()` rule.
- Besides the standard `sub` claim (the user id — clients should read the
  user id from `sub`, not a duplicate claim), the JWT also carries
  `firstName`, `lastName`, and `email` claims
  (`JwtTokenProvider.CLAIM_FIRST_NAME`/`CLAIM_LAST_NAME`/`CLAIM_EMAIL`) so
  clients can render basic profile info without a separate
  `GET /api/v1/users/{id}` call. These are set once at token issuance
  (login/refresh) and are not re-verified per request — clients needing
  guaranteed-fresh profile data should still call the users endpoint.
- `GET /api/v1/users` is paged and accepts two optional filters: `email`
  (case-insensitive partial match on the email, which is the username) and
  `role` (exact `Role` match). Omitted filters are ignored; both combine with AND.
- Every user, regardless of role, carries a plain `organizationId: UUID`
  pointing directly at an `organization.Organization` row (the directory
  entry described earlier) — the same id an `ADMIN` client would get back
  from `GET /api/v1/organizations`. `UserRequest.organizationId` is
  `@NotNull` and validated against `OrganizationService.getEntityById` on
  create/update (404 if it doesn't resolve). This is a plain column, **not**
  a JPA relation, so the `user` package stays decoupled from `organization`.
  `User.organizationId` never points directly at an `Insurer`/`ServiceProvider`
  row — see below for how `INSURER_USER`/`PROVIDER_USER` scoping bridges that
  gap.
- `UserResponse.organizationName` and the JWT's `organizationName` claim
  (`JwtTokenProvider.CLAIM_ORGANIZATION_NAME`, set at login/refresh) resolve
  `User.organizationId` via `OrganizationService.namesByIds` (batch id→name
  lookup, same pattern as `MedicalServiceResponse.departmentName`) — the same
  lookup for every role, since `organizationId` always means "the
  `Organization` row". `AuthServiceImpl.issueTokens` resolves the name fresh
  from the current `User` row on every login and refresh, so it is never
  stale inside a long-lived refresh token.
- Separately, `Insurer` and `ServiceProvider` each carry their own optional
  `organizationId: UUID` pointing at the same `organization.Organization`
  row — an ID-only reference, validated via `OrganizationService.getEntityById`
  on create/update (404 if the id doesn't resolve). Both `User.organizationId`
  and `Insurer`/`ServiceProvider.organizationId` point *at* the same
  `Organization` id space; they are just two different entities referencing
  the same directory entry, not a two-hop chain.
- Data scoping bridges `User.organizationId` (an `Organization` id) to the
  `Insurer`/`ServiceProvider` id that policies/claims/preauthorizations
  actually key on, via `InsurerService.findIdByOrganizationId`/
  `ServiceProviderService.findIdByOrganizationId` (each backed by
  `findFirstByOrganizationId` on the respective repository). For example,
  `PolicyServiceImpl.findScoped` resolves the current `INSURER_USER`'s
  `Insurer` id from their `organizationId` before filtering
  `findAllByInsurerId`; if no `Insurer`/`ServiceProvider` currently has that
  `organizationId`, scoping returns an empty page rather than falling back to
  unscoped access. `GET /api/v1/claims` (`ClaimServiceImpl.search`) and
  `GET /api/v1/claims/summary` scope the same way through `resolveDashboardScope`:
  `PROVIDER_USER` → the claim's `serviceProviderId`, `INSURER_USER` → the claim's
  own `insurerId` column (the `insurerIds` filter cannot widen it), everyone else →
  unscoped; an org-scoped user with no matching row gets an empty page/summary.
  (`ClaimServiceImpl.list`/`findScoped` keep the older unfiltered scoping for
  internal callers.) `ClaimServiceImpl.getById` likewise rejects an `INSURER_USER`
  reading another insurer's claim, and a `PROVIDER_USER` reading another
  service provider's claim, with `AccessDeniedException` (403). `VISITOR`
  tokens never reach these endpoints at all — see "Visitor self-service"
  under Mobile Auth. Claims
  saved with a null `insurerId` (predating `V026`) are invisible to insurer
  users. Roles gate *which endpoints* a user can call;
  `organizationId` (via this bridge) gates *which rows* they can see.
- `UserResponse` and the JWT (`JwtTokenProvider.CLAIM_SERVICE_PROVIDER_ID`/
  `CLAIM_INSURER_ID`) also expose the bridged `serviceProviderId`/`insurerId`
  directly, via `UserService.serviceProviderId(User)`/`insurerId(User)`
  (`UserServiceImpl`, reusing the same `findIdByOrganizationId` bridge above).
  `serviceProviderId` is populated only for `PROVIDER_USER` (`null`
  otherwise); `insurerId` only for `INSURER_USER` (`null` otherwise); both are
  `null` when the role doesn't match or the bridge can't resolve an
  `Insurer`/`ServiceProvider` for the user's `organizationId`. As with
  `organizationName`, `AuthServiceImpl.issueTokens` resolves both fresh from
  the current `User` row on every login and refresh.
- The direction of provisioning runs from `Organization` outward, not the
  other way round: `OrganizationServiceImpl.create` publishes an in-process
  `OrganizationCreatedEvent` (via `ApplicationEventPublisher`, synchronously
  within the same transaction) after saving.
  `organization.OrganizationCreatedListener` reads the new row back through
  `OrganizationService.getEntityById` and switches on `organizationType`:
  `INSURER` creates a matching `Insurer` via `InsurerService.create`,
  `SERVICE_PROVIDER` creates a matching `ServiceProvider` via
  `ServiceProviderService.create` (`name`/`email`/`phoneNumber`/`address`
  copied across; insurer-only fields like `policyToken`/`host`/`esignature`
  are left `null`), and `ADMIN` is a no-op — there's no entity to create.
  `ServiceProvider.longitude`/`latitude` are populated from
  `OrganizationCreatedEvent.longitude`/`latitude`, which mirror the
  `OrganizationRequest.longitude`/`latitude` submitted on the originating
  `POST /api/v1/organizations` call. `Organization` itself now persists
  these too (`OrganizationResponse` exposes them), so the `Organization`
  row and its linked `ServiceProvider` end up with the same values.
  Either create call is passed the originating `Organization.id` as
  `organizationId`, so the new `Insurer`/`ServiceProvider` is linked back in
  the same step (no separate "assign" call). Because the listener runs in
  the same transaction as the `Organization` create, a failure here (e.g. an
  `Insurer`/`ServiceProvider` name collision) rolls back the organization
  creation too. Creating an `Insurer`/`ServiceProvider` directly (with or
  without an `organizationId`) does **not** create an `Organization`.
- `PUT /api/v1/organizations/{id}` and `PATCH /api/v1/organizations/{id}`
  mirror edits the same way: after saving, `OrganizationServiceImpl.update`/
  `.patch` both publish the same `OrganizationUpdatedEvent`, and
  `organization.OrganizationUpdatedListener` looks up the matching
  `Insurer`/`ServiceProvider` via `findIdByOrganizationId` and, if one is
  found, calls its `update` with the fresh `Organization` fields read back
  through `OrganizationService.getEntityById` (same field mapping as the
  create-time listener) — for PATCH this is the already-merged entity, so a
  partial patch still produces a full, correct `Insurer`/`ServiceProvider`
  update. If no matching entity exists yet (e.g. it predates this linkage,
  or `organizationType` is `ADMIN`), the listener is a no-op — it never
  creates one. Directly updating an `Insurer`/`ServiceProvider` does **not**
  update the `Organization` it's linked to; propagation only runs
  `Organization` → `Insurer`/`ServiceProvider`. For `SERVICE_PROVIDER`, the
  `longitude`/`latitude` carried on `OrganizationUpdatedEvent` (from the
  `PUT`/`PATCH` request body) follow a different rule than the rest of the
  fields: a `null` on the event means "not supplied on this request"
  rather than "clear it" (this matters most for `PATCH`, where the field is
  simply omitted from the request) — `OrganizationUpdatedListener` fetches
  the linked `ServiceProvider`'s current `longitude`/`latitude` first and
  only overwrites the ones the event actually supplied, so an unrelated
  `Organization` edit (e.g. just `city`) can't silently wipe out a
  previously-set location.
- Provisioning continues one hop further: `InsurerServiceImpl.create`
  publishes an in-process `InsurerCreatedEvent` (via `ApplicationEventPublisher`,
  synchronously within the same transaction) after saving.
  `insurer.InsurerCreatedListener` responds by creating a starter `Policy`
  for that insurer via `PolicyService.create` (`status` left `null`, so
  `PolicyMapper` defaults it to `ACTIVE`) — every `Insurer`, whether created
  directly or provisioned from an `Organization`, ends up with a `Policy` to
  back visitors against without a separate manual step. As with the
  `Organization` → `Insurer`/`ServiceProvider` step, this runs in the same
  transaction as the `Insurer` create, so a failure here rolls back the
  insurer creation too.
- The `auth` feature owns login and JWT concerns and depends on `user`
  (service → service); `config/SecurityConfig` wires the JWT filter and
  role-based route rules.

## Exchange Rate

`GET /api/v1/exchange-rate?from=USD&to=KES` returns the current rate from
`CurrencyConversionService` (ExchangeRate-API, cached 24h per pair in the `fxRates` cache):

```json
{ "from": "USD", "to": "KES", "rate": 129.25 }
```

`from` defaults to `USD` and `to` to `KES`; both must be 3-letter codes (case-insensitive,
echoed upper-cased), otherwise 400. If the upstream API is unconfigured or failing the
endpoint returns 503 (`ExchangeRateUnavailableException`). **Access**: any authenticated user
except `KENYA_RE` (default rule).

## Layering Rules

- **Controller → Service → Repository**. Never skip a layer or call backwards.
- Every service is split into an **interface** (`XxxService`) and an
  **implementation** (`XxxServiceImpl`, annotated `@Service`). Controllers and
  other features depend only on the interface; the implementation is an
  injection-time detail. All business logic lives in the implementation.
- Controllers accept and return **DTOs only** — entities never cross the web
  boundary.
- Mappers convert between entities and DTOs so persistence details stay inside
  the feature.
- Cross-feature calls go **service → service** (for example,
  `ServiceProviderServiceImpl` may use `InsurerService`, never
  `InsurerRepository`).
- `common/` and `config/` must not depend on any feature package.

## Base Entity, Auditing & Soft Delete

Every entity extends `common/domain/BaseEntity` (`@MappedSuperclass`):

| Field | Type | Notes |
|---|---|---|
| `id` | `UUID` | Primary key, generated |
| `deleted` | `boolean` | Soft-delete flag, defaults to `false` |
| `createdDate` | `Instant` | `@CreatedDate` |
| `updatedDate` | `Instant` | `@LastModifiedDate` |
| `deletedDate` | `Instant` | Set when `deleted` flips to `true` |
| `createdBy` | `UUID` | `@CreatedBy` — public ID of the acting user |
| `updatedBy` | `UUID` | `@LastModifiedBy` — public ID of the acting user |

- Auditing is driven by `JpaAuditingConfig`, whose `AuditorAware<UUID>` reads
  the current user's public ID from the Spring Security context.
- **Soft delete**: repositories never hard-delete. Entities are annotated with
  `@SQLDelete(sql = "... set deleted = true, deleted_date = now() ...")` and
  `@SQLRestriction("deleted = false")`, so deleted rows drop out of queries
  automatically.

## Conventions

- Package names are lowercase and singular (`user`, `insurer`,
  `serviceprovider`).
- REST base paths are plural kebab-case (`/api/v1/users`,
  `/api/v1/service-providers`).
- Request DTOs are validated with `jakarta.validation` (`@Valid` in
  controllers).
- All errors are normalized to `ApiError` by `GlobalExceptionHandler`, always
  serialized as `application/json` regardless of the request's negotiated content
  type (so error bodies never fail on non-JSON `Accept`/path extensions).
  `IllegalStateException` → 409, `ResourceNotFoundException` → 404,
  `IllegalArgumentException` → 400, `MethodArgumentTypeMismatchException`
  (a `@RequestParam`/`@PathVariable` that fails to convert — e.g. a
  non-ISO date, an unparsable UUID, an unknown enum constant) → 400. Without
  the last of these, a malformed query param falls through to the catch-all
  `Exception` handler and reports a misleading 500 instead of a 400.
- `PATCH` endpoints are partial updates: every field on the patch DTO is
  optional, and only fields present (non-null) in the request are applied —
  unlike `PUT`, which requires the full resource and replaces every field.
  (`OrganizationController.patch`/`OrganizationPatchRequest` is the reference
  implementation; other `PATCH` endpoints in this codebase, e.g. `Visitor`'s
  `/status` and `/entry-exit`, are narrower single-purpose actions rather than
  general partial updates.)
- Database schema changes ship as Flyway migrations
  (`src/main/resources/db/migration/`); Hibernate `ddl-auto` is never used to
  manage the schema. See [Database Migrations (Flyway)](#database-migrations-flyway)
  for the file naming convention.

## REST Resources

| Feature           | Base Path                     | Entity Table        |
|-------------------|-------------------------------|---------------------|
| User              | `/api/v1/users`               | `users`             |
| Insurer           | `/api/v1/insurers`            | `insurers`          |
| Service Provider  | `/api/v1/service-providers`   | `service_providers` |
| Policy            | `/api/v1/policies`            | `policies`          |
| Benefit           | `/api/v1/benefits`            | `benefits`          |
| Visitor           | `/api/v1/visitors`            | `visitors`          |
| Visitor Benefit   | `/api/v1/visitor-benefits`    | `visitor_benefits`  |
| Pre-authorization | `/api/v1/preauthorizations`   | `preauthorizations` |
| Claim             | `/api/v1/claims`              | `claims`            |
| Claims Dashboard  | `/api/v1/claims/dashboard`    | — (aggregates `claims`) |
| Invoice           | `/api/v1/invoices`            | `invoices`          |
| Document          | `/api/v1/claims/{id}/documents`, `/api/v1/preauthorizations/{id}/documents`, `/api/v1/documents` | `documents` |
| ICD-11 Code       | `/api/v1/icd11-codes`         | `icd11_codes`       |
| Procedure         | `/api/v1/procedures`          | `procedures`        |
| Procedure Upload  | `/api/v1/procedures/uploads`  | `procedure_uploads`, `procedure_upload_rows` |
| Department        | `/api/v1/departments`         | `departments`       |
| Medical Service   | `/api/v1/medical-services`    | `medical_services`  |
| Organization      | `/api/v1/organizations`       | `organizations`     |
| Tourist Attraction | `/api/v1/tourist-attractions` | `tourist_attractions` |
| OTP               | `/api/v1/otps`                | `otps`               |
| Reports           | `/api/v1/reports`             | (reads from existing tables) |
| Member Statement  | `/api/v1/member-statements`   | — (computed, see [Member Statement Report](#member-statement-report)) |
| Exchange Rate     | `/api/v1/exchange-rate`       | — (live rate via `CurrencyConversionService`) |

## Policy Tokenization (Quota Management)

The system enforces **per-insurer policy quotas** to prevent insurers from overselling policies.

**Concept:**
- Each `Insurer` is allocated a fixed number of policies via `policyToken` (e.g., 1000 policies for Minet Insurance)
- When a `Visitor` is created using a policy backed by an insurer, that insurer's available quota decreases by 1
- The system prevents visitor creation if the policy's backing insurer has exhausted their quota (policyToken ≤ 0)
- If a visitor is deleted, the quota is restored

**Data Model:**
- `Insurer.policyToken: Long` — available (unconsumed) policies for this insurer
- `InsurerResponse.availablePolicies: Long` — exposed in API responses (same as policyToken, defaults to 0 if null)

**Event-Driven Flow:**

1. **Visitor Creation → Policy Consumption**
   - `VisitorServiceImpl.create()` validates that the backing insurer has `policyToken > 0`
   - If validation passes, visitor is saved and `VisitorCreatedEvent` is published
   - `PolicyConsumptionListener` receives the event and decrements `policyToken` for the backing insurer
   - The decrement is one atomic statement, `InsurerRepository.consumeOnePolicyToken` (`update insurers set policy_token = policy_token - 1 where id = ? and policy_token > 0`), not a read-modify-write on the entity: concurrent visitor creations for the same insurer can no longer lose a decrement, and the insurer row lock is held only for that statement. It returns 0 (logged as a warning, no organization sync) when the quota is null or already exhausted, e.g. a concurrent create took the last token after `requireInsurerWithQuota` passed. The new value is read back with `findPolicyTokenById` (a scalar query, so it ignores the stale entity in the session) and is what gets written to the organization
   - Example: Minet Insurance 1000 → 999 when first visitor is created

2. **Visitor Deletion → Policy Restoration**
   - `VisitorServiceImpl.delete()` soft-deletes the visitor and publishes `VisitorDeletedEvent`
   - `PolicyRestorationListener` receives the event and restores (increments) `policyToken` for the backing insurer
   - Like the decrement, the increment is one atomic statement, `InsurerRepository.restoreOnePolicyToken` (`policy_token = coalesce(policy_token, 0) + 1`, so a null quota becomes 1); the new value is read back with `findPolicyTokenById` and synced to the organization
   - Example: Minet Insurance 999 → 1000 when that visitor is deleted

3. **Organization Write-Back**
   - `Organization.policyToken` mirrors the linked insurer's token (organization → insurer on PUT/PATCH via `OrganizationUpdatedListener`; insurer → organization in the other direction)
   - After `PolicyConsumptionListener`/`PolicyRestorationListener` change the insurer's token, and after `InsurerService.update`, `OrganizationService.syncPolicyToken(organizationId, token)` copies the value onto the insurer's organization (no-op when the insurer has no `organizationId`). It publishes no event, so it cannot loop back into the insurer.
   - Result: `GET /api/v1/organizations/{id}` reflects consumed/restored policies
   - `V202610261810__backfill_organization_policy_token.sql` one-off copied each insurer's token onto its organization (skipping organizations linked to more than one insurer) to fix drift from before the write-back existed

4. **Quota Exhaustion**
   - When `policyToken` reaches 0, any attempt to create a visitor using that insurer's policy fails with:
   - `IllegalStateException: "Insurer 'Minet Insurance' has no available policies left"`
   - HTTP 400 (Bad Request)

**Implementation Details:**

| Component | Responsibility |
|-----------|-----------------|
| `PolicyConsumptionListener` | Listens to `VisitorCreatedEvent`; atomically decrements `policyToken` for the backing insurer via `InsurerRepository.consumeOnePolicyToken` |
| `PolicyRestorationListener` | Listens to `VisitorDeletedEvent`; atomically restores `policyToken` for the backing insurer via `InsurerRepository.restoreOnePolicyToken` |
| `VisitorServiceImpl.requireInsurerWithQuota()` | Pre-creation validation; checks the backing insurer has available policies, returns it |
| `VisitorServiceImpl.delete()` | Publishes `VisitorDeletedEvent` after soft-delete |
| `InsurerResponse.availablePolicies` | Exposes quota count in API responses for admin monitoring |

**Example API Usage:**

```bash
# Create insurer with 1000 policies
POST /api/v1/insurers
{
  "name": "Minet Insurance",
  "policyToken": 1000
}

# Create policy linked to insurer
POST /api/v1/policies
{
  "insurerId": "<insurer-id>",
  "status": "ACTIVE"
}

# Create first visitor → Minet.policyToken: 1000 → 999
POST /api/v1/visitors
{ "policyId": "<policy-id>", ... }

# Create second visitor → Minet.policyToken: 999 → 998
POST /api/v1/visitors
{ "policyId": "<policy-id>", ... }

# Check available policies
GET /api/v1/insurers/<insurer-id>
# Response includes: "availablePolicies": 998

# After 1000 visitors created, next attempt fails
POST /api/v1/visitors
# 400 Bad Request: "Insurer 'Minet Insurance' has no available policies left"
```

## Claim & Pre-authorization Documents

Supporting files (claim form, invoice scans, medical reports) for a claim or
pre-authorization live in the `document` feature. **Only PDFs are accepted**;
every upload is merged into **one** PDF, stored in a private Azure Blob
container, and recorded as a single `documents` row.

**Package `document/`**: `Document` (entity), `DocumentRepository`,
`DocumentService` / `DocumentServiceImpl`, `DocumentController`,
`PdfMergeService` + `MergedPdf` (validate + merge), `DocumentStorage`
(interface) with `AzureBlobDocumentStorage` and `LocalFileDocumentStorage`,
`DocumentOwnerType` (`CLAIM`, `PREAUTHORIZATION`), `DocumentType`
(`CLAIM_FORM`, `INVOICE`, `MEDICAL_REPORT`, `OTHER`), and DTOs
`DocumentResponse` / `SourceFileInfo`. Settings are in `config/DocumentProperties`
(`app.documents.*`).

**Entity `documents`** (extends `BaseEntity`, soft-deleted): `ownerType`,
`ownerId` (ID only, no FK, per the cross-feature rule), `documentType`,
`filename`, `contentType` (always `application/pdf`), `pageCount`, `sizeBytes`,
`sha256`, `storageKey`, `sourceFiles` (JSON array of `{filename, sizeBytes,
pageCount}` for each merged input — metadata only, the originals are **not**
kept), `uploadedBy`, `uploadedByOrganizationId`. The storage key is
`{ownerType}/{ownerId}/{documentId}` (owner type lower-cased, `documentId` the
row's own id) and is never derived from a user filename.

**Endpoints**

| Method | Path | Roles |
|---|---|---|
| POST | `/api/v1/claims/{id}/documents` | ADMIN, PROVIDER_USER, CONTACT_CENTER |
| GET | `/api/v1/claims/{id}/documents` | any authenticated user |
| POST | `/api/v1/preauthorizations/{id}/documents` | ADMIN, PROVIDER_USER, CONTACT_CENTER |
| GET | `/api/v1/preauthorizations/{id}/documents` | any authenticated user |
| GET | `/api/v1/documents/{id}/content` | any authenticated user (streamed through the API) |
| DELETE | `/api/v1/documents/{id}` | ADMIN, PROVIDER_USER, CONTACT_CENTER |

Upload is `multipart/form-data`: repeated `files` parts (PDFs, in the order
they should appear in the merged document), `documentType`, and an optional
`title` used for the merged filename. The response is `201` with one
`DocumentResponse`. Download sends `Content-Disposition: attachment` and
`X-Content-Type-Options: nosniff`.

**Merge pipeline** (`PdfMergeService`): each file must have content type
`application/pdf` and start with the `%PDF-` magic bytes, be within the
per-file and combined size limits, parse with PDFBox, and not be encrypted;
the total page count is capped. PDFs are copied to a temp directory, merged
with `PDFMergerUtility` (temp-file stream cache, so large uploads do not sit
in heap), hashed, streamed to `DocumentStorage`, and the temp directory is
deleted. The upload is all-or-nothing: any invalid file rejects the whole
request and nothing is stored. Because the row id is generated on insert and
the blob key embeds it, the row is inserted first inside a transaction
(`TransactionTemplate`), then the blob is written under that id, then the
transaction commits. If the blob write fails the row is rolled back; if the
commit fails the blob is deleted, so a row is never visible without its blob. Merging flattens the inputs, so the originals
and any per-file document type are not recoverable — upload separate document
types in separate calls.

**Errors**: `400` no files, invalid/corrupt/encrypted PDF, too many files or
pages; `415` a file that is not a PDF (`UnsupportedDocumentTypeException`);
`413` a size limit exceeded (`DocumentTooLargeException`,
`MaxUploadSizeExceededException`); `409` the owner no longer accepts changes;
`404` unknown document, or an owner outside a `PROVIDER_USER`'s service provider.
`503` the blob store failed (`DocumentStorageException`, thrown by both `DocumentStorage`
backends; the cause is logged, the response carries a generic message); `400` also covers a
malformed multipart body (`MultipartException`). Any other unhandled exception is now logged
with its stack trace by `GlobalExceptionHandler.handleUnexpected` before the generic `500`.

**Access rules**: the owning claim / pre-authorization is resolved through
`ClaimService.getEntityById` / `PreauthorizationService.getEntityById`
(never their repositories). A `PROVIDER_USER` can only reach owners of their own
service provider, on every operation including download; out-of-scope owners
are reported as not found. Documents can be uploaded or deleted only while a
claim is editable (`OPEN`, `AWAITING_MORE_INFORMATION` or `SUBMITTED`, see
`ClaimStatus.isEditable()`), or a pre-authorization is `PENDING`, `INCOMPLETE`,
`DISCHARGE_REQUESTED`, or an admitted inpatient stay (`APPROVED`/`PARTIALLY_APPROVED` with `visitType = INPATIENT`)
(`PreauthorizationStatus.acceptsDocuments(visitType)` — an incomplete request or an ongoing stay can be topped up
with supporting documents, e.g. a discharge summary); reads are
always allowed. Delete is limited to ADMIN or the uploader, soft-deletes the
row, and removes the blob on a best-effort basis (a failure is logged as an
orphan). There is no separate audit table: upload, download and delete are
logged at INFO with user, document and owner ids.

**Configuration** (`app.documents.*`, env-overridable): `storage` (`azure` or
`local`, default `local`), `max-files` (10), `max-file-size-bytes` (10 MB),
`max-total-size-bytes` (25 MB), `max-total-pages` (100),
`azure.connection-string` (env `DOCUMENTS_AZURE_CONNECTION_STRING`, never
committed), `azure.container` (`claim-documents`), `local.path`. The
`local` backend is for development and tests only; the container is created on
startup if missing. `spring.servlet.multipart` limits (25 MB) still apply first.

**Migration**: `V202610151607__create_documents.sql` creates `documents` with an
index on `(owner_type, owner_id)`. The `claim_documents` table and
`Claim.documentIds` remain for backward compatibility (the claim API still
accepts and returns `documentIds`) and are deprecated in favour of this feature.

## Messaging (RabbitMQ)

- Uses `spring-boot-starter-amqp`, with exchanges, queues, and bindings
  declared in `config/RabbitConfig.java`.
- Services publish domain events through `common/messaging/EventPublisher`
  (a thin wrapper over `RabbitTemplate`) — for example `claim.approved`,
  `preauthorization.decided`, and `policy.activated` — to drive notifications
  and downstream integrations.
- Listeners (`@RabbitListener`) live inside the feature package that consumes
  the event.

## Notifications (Policy Document Email)

> **Email sending is off the request thread.** The `@TransactionalEventListener(AFTER_COMMIT)`
> listeners that send email are `@Async`. The OTP listeners (`otp.OtpNotificationListener`,
> `mobileauth.VisitorOtpNotificationListener`) use `AsyncConfig.NOTIFICATION_EXECUTOR` (2–4 threads,
> queue 500, `CallerRunsPolicy` so an OTP is never dropped; they are light). The heavy activation email
> (`VisitorActivatedNotificationListener`: PDF rendering + serialized SMTP, seconds each) uses its own
> `AsyncConfig.ACTIVATION_EMAIL_EXECUTOR` (2 threads, queue 500) which **drops on overflow with a
> warning** instead of running on the caller: under `CallerRunsPolicy` a full queue made the HTTP thread
> render and send the email itself while still holding its Hikari connection, which exhausted the pool
> in production. A dropped email leaves `activationEmailSentAt = null`, so `ActivationEmailResendJob`
> delivers it later. An AFTER_COMMIT callback runs
> before the request's JDBC connection is released, so a synchronous SMTP call used to pin one Hikari
> connection per request and exhaust the pool ("Connection is not available") when SMTP was slow.
> SMTP also has 10s connect/read/write timeouts (`spring.mail.properties.mail.smtp.*` and
> `DefaultSmtpSenderFactory`). `EmailService` still serializes the SMTP exchange (Office 365 432
> concurrent-connection limit) but releases the lock while sleeping between retries.
>
> **AFTER_COMMIT reads tolerate standby lag.** pgpool load-balances SELECTs onto async streaming
> standbys (~2ms replication delay), so the first read in an `@Async` AFTER_COMMIT listener can miss a
> row that was just committed (`ResourceNotFoundException: Visitor not found`).
> `VisitorActivatedNotificationListener` therefore loads the visitor through `getVisitorAfterCommit`,
> which retries up to 5 times with a linear 100ms backoff (~1s total) before rethrowing.
>
> **Outbound HTTP never holds a DB connection.** All `RestClient`s (biometrics microservice,
> exchange-rate API) get a 5s connect / 15s read timeout from `HttpClientConfig`
> (`app.http-client.connect-timeout` / `read-timeout`). `BiometricVerificationServiceImpl.create`
> and `resend` run with `Propagation.NOT_SUPPORTED`: `create` commits the PENDING row, calls the
> microservice, then commits the eKYC details in a second short transaction (via
> `TransactionTemplate`). If the microservice call fails the inserted row is deleted and the
> exception rethrown, matching the old single-transaction rollback behaviour. Exchange-rate
> lookups in invoice/claim services still run inside their transactions but are cached for 24h
> and bounded by the timeouts.
>
> Hikari leak detection is on (`spring.datasource.hikari.leak-detection-threshold`, default 20s,
> env `DB_LEAK_DETECTION_THRESHOLD_MS`): any code holding a pooled connection longer than that logs
> a warning with the stack trace of where the connection was acquired. Use it to find pool exhaustion
> causes ("Connection is not available" errors).
>
> **pgpool in front of the DB.** Production reaches Postgres through pgpool-II, which closes clients
> idle longer than `client_idle_limit` (120s) — surfacing in the app as `child connection forced to
> terminate due to client_idle_limit:120` and `Connection is closed` on rollback. Hikari therefore
> pings idle connections every 60s (`keepalive-time`, env `DB_KEEPALIVE_TIME_MS`) and pgjdbc has
> `socketTimeout` 60s (env `DB_SOCKET_TIMEOUT_SECONDS`), `connectTimeout` 10s and `tcpKeepAlive`, so a
> connection killed by the proxy fails fast instead of blocking a request thread forever.

When a `Visitor`'s cover becomes `ACTIVE`, the `notification` package sends
them a single email — their personalized policy certificate plus the "Welcome
to Kenya" Welcome Pack copy and attachment. This used to be two separate
emails (a policy-document email from this listener and a second, independent
"Welcome Pack" email from `WelcomePackNotificationListener`); the two were
folded into one so the visitor gets exactly one activation email, per
`prompts.md`. The subject line and HTML body are the former Welcome Pack
copy (`Welcome to Kenya – Your Medical Cover Is Now Active`, minus the "RE:"
prefix it carried when it was a follow-up to a separate first email — with
only one email now, "RE:" no longer applies), covering emergency contacts,
cover benefits, accredited-hospital lookup instructions, and mobile app
download links (a clickable Google Play badge image linking to
`https://play.google.com/store/apps/details?id=com.kenyacares.mobile`, with the
badge hosted on Dropbox and rewritten via `LogoUrlNormalizer`, plus an inline App Store badge
(`templates/assets/app-store-logo.png`, sent as CID `app-store-badge`) linking to
`https://apps.apple.com/ml/app/jambo-care/id6811793985`). The two badges sit side by side in a
single-row layout table, vertically centred and normalised to the same 48px height:

The activation email is not BCC'd to anyone. `EmailService` has a `send(...)` overload
taking a BCC list; an empty list adds no BCC header.
The activation email is not CC'd to the insurer either (the insurer's `contactEmail` is no
longer copied); `send(...)` still takes a CC list alongside the BCC list, and an empty list adds no CC header.

The email closes with the bundled signature banner
(`templates/Inbound-Travel-Health-Esignature.png`) after the text sign-off. It is
embedded inline (`cid:email-signature`) rather than hosted: `EmailService` has a
`send(...)` overload taking a list of generic `InlineImage` records (content id,
content type, bytes). If the image can't be loaded from the classpath it is logged
and the email goes out without it.

- `VisitorActivatedNotificationListener` sends the certificate on two paths,
  both gated on `ACTIVE`: `VisitorStatusChangedEvent` with `newStatus == ACTIVE`
  (a transition), and `VisitorCreatedEvent` when the newly created visitor is
  already `ACTIVE` (the default status), so visitors created active still get a
  certificate without a separate activation step. Unlike
  the sibling `visitorbenefit.VisitorStatusChangedListener` (which stays
  synchronous and in-transaction because it must mirror the status onto
  `VisitorBenefit` rows consistently), this listener uses
  `@TransactionalEventListener(phase = AFTER_COMMIT)`: sending mail over SMTP
  inside the same transaction that changed the visitor's status would risk
  rolling back a legitimate status change if the mail server is slow or
  unreachable. Any failure here is caught and logged, never propagated — a
  broken mail server must never affect the visitor status API's correctness.
  Re-activation (e.g. `ACTIVE` → `SUSPENDED` → `ACTIVE`) intentionally
  re-sends the certificate; that's treated as a new, valid activation, not a
  duplicate to guard against. Nothing is sent (logged at WARN) until the
  visitor holds a `VisitorBenefit` for every live catalog benefit — the
  certificate must carry a full schedule of benefits, never "No benefits
  assigned yet." When the email goes out, `Visitor.activationEmailSentAt`
  (`visitors.activation_email_sent_at`) is stamped. If it was held back,
  `VisitorBenefitAssignedEvent` (published by `VisitorBenefitService.create`)
  triggers a send once the last catalog benefit is assigned — only for an
  `ACTIVE` visitor whose `activationEmailSentAt` is null, so this path sends at
  most once.
- `activationEmailSentAt` is only stamped when `EmailService` reports delivery
  (it retries transient SMTP 4xx replies up to 3 times). Visitors still
  unstamped — SMTP outage, or benefits incomplete at activation time — are
  picked up by `ActivationEmailResendJob` (`@Scheduled`, `app.mail.resend.*`:
  `interval` PT10M (ISO-8601), `min-age` PT5M so the AFTER_COMMIT listener goes first,
  `max-age` P7D, `batch-size` 50, `enabled`). It calls
  `VisitorActivatedNotificationListener.resendActivationEmailIfPending`, which
  re-checks the visitor is still ACTIVE and un-emailed. Visitors created before
  the `activation_email_sent_at` migration were back-filled as already emailed,
  so they are never re-sent. Multi-instance deployments could rarely send twice.
- **Manual resend:** `POST /api/v1/visitors/by-passport/resend-activation-email?passportNumber=…`
  (`ActivationEmailController` → `VisitorActivatedNotificationListener.resendActivationEmailByPassportNumber`)
  re-sends the activation email for visitors who report never receiving it. It sends
  **regardless of `activationEmailSentAt`** and re-stamps it on delivery. Synchronous: `200`
  `{visitorId, message}` when delivered; `404` unknown passport; `409` if the visitor is not
  `ACTIVE`, the benefit schedule is incomplete, or SMTP delivery failed.
- **Certificate + receipt download:** `GET /api/v1/visitors/{id}/policy-documents`
  (`PolicyDocumentController` → `VisitorActivatedNotificationListener.generateCertificateAndReceiptPdf`)
  returns `application/pdf`: the policy certificate merged with the premium receipt — the same
  document attached to the activation email. Works for any visitor status; `404` unknown visitor.
  The certificate must list every catalog benefit: a visitor missing some is first given them
  (`VisitorBenefitService.provisionMissingCatalogBenefits`, the same logic as
  `POST /api/v1/visitor-benefits/by-passport`, which publishes `VisitorBenefitAssignedEvent` so a
  held-back activation email may go out). `409` only if the schedule is still incomplete afterwards
  (e.g. an empty benefit catalog). Sends no email itself.
- **Policy wording download:** `GET /api/v1/visitors/{id}/policy-document`
  (`PolicyDocumentController` → `generatePolicyWordingPdf`) returns `application/pdf`: the
  `Inbound-Travel-Health-Policy-Document.pdf` wording, insurer-branded with the policy agreement
  page filled in for the visitor — the "Policy Document.pdf" email attachment. Any visitor status;
  `404` unknown visitor; `409` if the bundled wording can't be read. Never cached per visitor.
- **Welcome Pack download:** `GET /api/v1/welcome-pack` (`WelcomePackController` →
  `getWelcomePackPdf`) returns the bundled Minet Welcome Pack PDF, identical for every visitor.
  `409` if the bundled file can't be read.
- The listener composes data via `VisitorService`, `PolicyService`,
  `VisitorBenefitService`, and `InsurerService` (the same "fan-in at a
  boundary" shape already used for `VisitorDetailResponse`), builds a
  `PolicyDocumentData` holder (internal to
  the package, not a DTO — it never crosses the web boundary), and passes it
  to `PolicyDocumentRenderer`. The underwriter logo comes from the first
  backing insurer with a non-blank `Insurer.logoUrl`; when present the template
  renders it as an `<img>`, otherwise it falls back to the dashed placeholder.
  Logo URLs are normalized by `common.util.LogoUrlNormalizer` so they return
  raw image bytes: Dropbox share links (`www.dropbox.com/...?dl=0`, which serve
  an HTML preview the PDF renderer can't read) are rewritten to the
  `dl.dropboxusercontent.com` direct-download host with `dl=1`. Normalization
  is applied both on save (`InsurerMapper`) and defensively at render time (for
  any logo stored before this was added).
- `PolicyDocumentRenderer` has no dependency on any other feature's service —
  it only knows how to render `templates/policy-certificate.html` (Thymeleaf) to
  HTML, then converts that HTML to PDF bytes via `openhtmltopdf`. The masthead
  shows only the underwriter's logo, centered — it carries no Government of
  Kenya branding (no crest, no "REPUBLIC OF KENYA" / "MINISTRY OF HEALTH" /
  "KENYA CARES" text). The
  template deliberately excludes `Visitor.underlyingConditions`: none of the
  real insurer certificates this template is modeled on embed a free-text
  medical-conditions field, and there's no reason to widen PII exposure over
  email with it (see `policy-document-analysis.md` for the full reference
  analysis).
- Each visitor's certificate carries a `Visitor.certificateSerialNumber`
  (`<INSURER-PREFIX>-<YEAR>-<6-digit sequence>`, e.g. `ACME-2026-000123`),
  minted by `CertificateSerialNumberGenerator` (mirrors
  `procedure.ProcedureCodeGenerator`'s shape: a Postgres sequence,
  `certificate_serial_seq`, `nextval()`'d via `VisitorRepository`, formatted
  with the first word of the issuing insurer's name uppercased as prefix and
  the mint-time calendar year as a label — the sequence itself is global and
  never resets). `VisitorServiceImpl` mints it once, the first time a visitor
  transitions to `ACTIVE` (either at `create()` or via `applyStatusUpdate()`),
  and persists it on `Visitor`; it's left untouched on any later
  `SUSPENDED → ACTIVE` reactivation, so one visitor keeps the same serial for
  the life of their cover even though the certificate email itself is
  re-sent. It's rendered in the certificate's `.meta` strip and referenced by
  the verification copy ("Verify this certificate at kenyacares.go.ke/verify
  using the Certificate Serial Number above").
- The activation email carries up to four attachments: a single
  `Insurance Policy.pdf` (the certificate), the policy wording sent as
  `Policy Document.pdf` (rendered from `templates/Inbound-Travel-Health-Policy-Document.pdf`),
  the bundled `templates/Inbound_Travel_Welcome_Pack.pdf`, and the bundled
  `templates/Inbound_Travel_Emergency_Health_Insurance_FAQS.pdf` (sent as `Inbound-Travel-Health-FAQs.pdf`).
  The base wording, Welcome Pack and FAQs PDFs are each loaded once from the classpath and cached
  (`rawPolicyDocumentCache`, `welcomePackPdfCache`, `faqsPdfCache`); if any bundled
  document can't be read, that load is logged and skipped so the rest of the
  email still goes out. When the backing insurer has a logo and/or e-signature URL,
  `PolicyDocumentRenderer.brandPolicyWording` overlays the logo at the
  top-right of page 1 (36pt margins), and the e-signature on every interior page
  (not the full-bleed front and back covers), via
  PDFBox (`PDPageContentStream` + `PDImageXObject`, aspect ratio preserved).
  On every interior page except the "POLICY AGREEMENT" page (page 3) the
  e-signature is horizontally centered on the footer line (between the
  "Administered by…" text and the Minet logo), scaled to fit a 150×22pt box
  8pt above the bottom edge — body text on some pages runs down to ~38pt, so
  nothing higher is free on every page; on page 3 it's instead placed directly
  on the "For and Behalf of the Company" / "Signature:" line (scaled to fit a
  125×22pt box), since that's the actual signature the document calls for.
  The page 3 blank positions are hardcoded for
  `Inbound-Travel-Health-Policy-Document.pdf` and guarded by a test that fills
  the real bundled PDF — re-measure them if the wording PDF is replaced.
  The branded result is cached per insurer (`brandedPolicyDocumentCache`,
  keyed by `Insurer.id`), since the wording document is no longer identical
  for every insurer. Both overlay URLs are optional and independent — an
  insurer with only a logo gets just the page-1 overlay, and vice versa — and
  a branding failure (unreachable logo/e-signature URL) falls back to the
  unbranded wording PDF rather than dropping the attachment.
- Page 3 of the wording PDF ("POLICY AGREEMENT") is a recital and signature
  block full of pre-printed blank underscores. After the (cached, insurer-only)
  branding step, `PolicyDocumentRenderer.fillPolicyAgreementDetails` draws the
  Company (insurer) and Insured (visitor) details onto those blanks via the
  same PDFBox content-stream approach, using `PDType1Font`/`showText` at
  coordinates measured against the bundled PDF's fixed layout: the insurer's
  name (recital + signature block), a short PO Box number extracted from
  `Insurer.address`, "Nairobi" as the signing location, the visitor's full
  name (signature block), and the issue date (both a compact `dd/MM/yy` form
  for the narrow recital blank and the full `dd MMM yyyy` form in the
  signature block, matching each blank's available width). The visitor has no
  e-signature image on file — only the insurer does, applied in
  `brandPolicyWording` above — so the visitor's email address is written onto
  the Insured's "Signature:" line as their signature-in-lieu. The recital's
  brief inline mentions of the Insured's name/PO Box sit in only a few points
  of blank space between underscores — too narrow for a real name or address
  — so those two are deliberately left blank; the Insured's name is instead
  filled into the much wider signature-block "Name:" line. Unlike
  `brandPolicyWording`, this step is **never cached**: it's called fresh for
  every visitor, after the per-insurer cache lookup, because it carries
  visitor PII (the visitor's name and email) that must not be reused across
  visitors of the same insurer. A failure here logs and falls back to the
  branded-but-unfilled document rather than dropping the attachment. The
  first attachment is itself the policy certificate and the premium receipt
  (see below) merged into one
  continuous multi-page PDF — `PolicyDocumentRenderer.mergePdfs(byte[]...)`
  concatenates the two already-rendered PDF byte arrays via PDFBox's
  `PDFMergerUtility` (PDFBox is already a transitive dependency of
  `openhtmltopdf-pdfbox`; no new library was added), rather than combining
  the two Thymeleaf templates into one HTML document — each page keeps its
  own independent layout/margins, and the certificate/receipt templates
  didn't need to change.
- Both the certificate and the premium receipt use the Minet red-themed design
  (red `#e32727` accents, slab-serif font stack `Rockwell, 'Roboto Slab', Georgia, serif`)
  and end with an "Administered by Minet Kenya Consulting" footer carrying the Minet
  logo (`templates/assets/minet-logo.png`, loaded once by `PolicyDocumentRenderer`
  and passed to both templates as the `minetLogoUrl` data URI).
- The premium receipt is rendered the same way as the certificate —
  `PolicyDocumentRenderer.renderPremiumReceiptPdf` processes
  `templates/premium-receipt.html` (Thymeleaf) to HTML then to PDF via
  `openhtmltopdf` — from a `PremiumReceiptData` holder (visitor full name,
  passport number, certificate serial number, visitor address, visitor
  nationality, insurer name, insurer logo URL, insurer address, total
  premium — now age-tiered, see below). `certificateSerialNumber` is `Visitor.certificateSerialNumber`
  (the same value shown on the policy certificate) reused as the receipt's
  "Receipt No." field; `visitorAddress`/`insurerAddress` are the plain
  `Visitor.address`/`Insurer.address` strings and `visitorNationality` is
  `Visitor.nationality` (country of origin), all unstructured and possibly
  empty, rendered in a "RECEIVED FROM" / "INSURER" two-column address block
  immediately below the banner (nationality as an extra line under the
  visitor's address; the insurer's address line has a hardcoded ", Kenya"
  suffix appended in the template — the insurer is always Kenya-based), each
  line only shown when non-empty. The meta strip also reuses `passportNumber`
  as "Account No." and `visitorFullName` as "Account Name" — no separate
  bank-account concept exists, these are the same visitor fields shown
  elsewhere on the receipt. `totalPremium` is the only levy-related value
  still shown, and unlike every other field on the receipt it's not a flat
  echo of visitor/insurer data — `VisitorActivatedNotificationListener` calls
  `PremiumReceiptService.calculateTotalPremium()`,
  which returns the flat `totalPremium` (USD 44) configured on the singleton
  config exposed by `GET /api/v1/premium-receipts` (see
  [Premium Receipt (Singleton Levy Rates)](#premium-receipt-singleton-levy-rates)).
  There is no age check: every visitor's receipt reads the same amount. It is
  echoed unchanged in the bottom `TOTAL PREMIUM (USD)` row. The levy rate
  fields (`pcfLevy`, `insurancePremiumLevy`, `stampDuty`, `trainingLevy`) are
  fetched from that same config for the admin-facing API but are no longer
  passed into `PremiumReceiptData` or shown on the receipt — there is no
  breakdown section any more, only the total. Directly below the total,
  `common/util/AmountInWordsConverter.toWords` spells `totalPremium` out
  (e.g. `68044.00` → "Sixty Eight Thousand and Forty Four Only", with a
  "and NN/100" fraction appended only when cents are non-zero) — computed by
  `PolicyDocumentRenderer.renderPremiumReceiptHtml` and passed as
  `totalPremiumInWords`, shown under a "TOTAL AMOUNT RECEIVED IN WORDS:"
  label matching the wording style on Minet's cheque/receipt vouchers. Like
  the rest of this listener, a failure anywhere in this path (including
  rendering) is caught by the same top-level try/catch and blocks the whole
  activation email rather than partially sending it.
- The template is styled as a boxed A4 voucher (red banner title, bordered
  meta/address tables) matching the other certificate/claim receipt
  templates' layout conventions, rather than the earlier narrow thermal
  cash-register mockup. At the top of the receipt, the same `Insurer.logoUrl`
  used on the certificate (already normalized by `LogoUrlNormalizer`) is
  rendered as a centered `<img>`, falling back to a dashed
  `[ INSURER LOGO ]` placeholder box when the insurer has no logo —
  mirroring the certificate masthead's img/placeholder pattern.
- `common/email/EmailService` is a thin, domain-agnostic wrapper over
  `JavaMailSender` (mirrors `common/messaging/EventPublisher`'s catch-and-log
  style) — it never logs the email body or PDF bytes, only the outcome. It
  accepts either a single attachment or a `List<EmailAttachment>`.
- SMTP config (`spring.mail.*`) is sourced from `SMTP_*` env vars with
  STARTTLS explicitly required (Spring Boot does not enable it by default);
  `app.mail.from` and `app.mail.emergency-assistance.{phone,email}`
  (`config/MailProperties.java`) hold the small amount of static content our
  domain model doesn't capture (a 24/7 helpline is not stored per policy —
  every reference insurer hardcodes it too).
- No "document sent" tracking column exists — a resend on re-activation is
  desired behavior, not a defect.

## Visitor Bulk Upload

Full design and trade-offs: `visitors-bulk-upload-api-design.md`.

- **Endpoints** (`ADMIN`, `CONTACT_CENTER`): `POST /api/v1/visitors/bulk` takes a JSON array of
  `VisitorRequest` and returns `202` with a job (`id`, `status`, counters); `GET /api/v1/visitors/bulk/jobs/{id}`
  returns progress; `GET /api/v1/visitors/bulk/jobs/{id}/errors` pages per-row failures (`rowNumber`,
  `passportNumber`, `message`); `GET /api/v1/visitors/bulk/jobs?status=RUNNING` pages jobs (newest first,
  `status` optional: `QUEUED|RUNNING|COMPLETED|FAILED`, unknown value → 400; `ADMIN` sees all jobs, others only
  the ones they submitted). A job is visible to its submitter and `ADMIN` only (others get 404).
- **Statuses:** `QUEUED → RUNNING → COMPLETED | FAILED`. `COMPLETED` = every row attempted (see `failedRows`);
  `FAILED` = the job itself did not finish (crash or restart; `failureReason`).
- **Processing:** `VisitorBulkJobRunner` runs on the single-thread `bulkUploadExecutor` (queue 5; a full queue
  gives 409), validates each row with Bean Validation, and creates the valid rows **100 at a time** through
  `VisitorService.createBatchForBulk`: one transaction per chunk, JDBC-batched inserts, each distinct policy and
  insurer read once per chunk, duplicate passports found with one `IN` query (plus in-chunk duplicates), and
  certificate serials taken from one `generate_series` sequence call. The same rules as a single create apply
  per row and a failing row is reported in its own slot (`BulkCreateResult`), so partial success is kept: bad
  rows are recorded, good rows stay. If the database rejects the chunk as a whole (e.g. a unique-constraint
  race) the transaction rolls back and the runner retries that chunk row by row with `createForBulk`, one
  transaction each. Counters and row errors are flushed at a chunk boundary once 500 rows or 2 s have passed
  since the last flush (and at the end), so a slow job is never silent. **Abort:** if 5 rows in a row (in the
  row-by-row fallback) fail because the database is unreachable (pool exhausted /
  connection lost: `SQLTransientException`, `CannotCreateTransactionException`,
  `DataAccessResourceFailureException`, Hibernate `JDBCConnectionException` anywhere in the cause chain) the job
  stops as `FAILED` with a `failureReason` naming the row it stopped at and how many rows were not attempted,
  instead of spending a 30 s connection timeout per remaining row. Rows already created are still finished
  (tokens); ordinary row errors (validation, duplicate passport) never abort. Resubmitting is
  safe. The submitter's `Authentication` is restored on the worker so audit columns match.
- **No activation email:** bulk-created visitors never receive the activation email. Both bulk create paths
  stamp `Visitor.activationEmailSentAt` at insert, so the `onVisitorBenefitAssigned` listener and
  `ActivationEmailResendJob` (which only act on ACTIVE visitors with a null timestamp) skip them. A later
  `SUSPENDED` → `ACTIVE` transition or the manual by-passport resend still sends it.
- **Skipped side effects:** `createForBulk`/`createBatchForBulk` publish **no** `VisitorCreatedEvent`, so
  `VisitorCreatedListener` (benefits), `PolicyConsumptionListener`, `MinetVisitorSyncListener` and the
  activation-email `onVisitorCreated` are never invoked for bulk rows. Bulk-created visitors get
  **no `VisitorBenefit` rows** and are **not sent to Minet** (`sentToMinet` stays false; a visitor can still be
  sent manually via the by-passport Minet sync). The one deferred step is insurer-token consumption: since
  the listener never runs, after every 100 rows the runner calls
  `InsurerService.consumePolicyTokens` (one clamped decrement per insurer, organization token synced once). A
  token failure is logged and sets `failureReason` on the `COMPLETED` job. Quota is checked per row against a
  token at most one chunk stale, so a nearly exhausted insurer can overshoot by up to 99 visitors (the token is
  clamped at 0).
- **Limits:** `app.visitor-bulk.max-rows` (default 100000) → 400 above it. Row payloads live in memory, so jobs
  `QUEUED`/`RUNNING` at startup are marked `FAILED` (single-instance assumption); resubmitting is safe because
  existing passports are reported as duplicates.
- **Tables:** `visitor_bulk_jobs`, `visitor_bulk_job_errors` (migration `V202612090815__create_visitor_bulk_jobs.sql`).

## Minet Visitor Sync

Every newly created visitor is pushed to the Minet system.

- **Trigger:** `MinetVisitorSyncListener` handles `VisitorCreatedEvent` with
  `@TransactionalEventListener(AFTER_COMMIT)`, so Minet only ever sees committed
  visitors. Any failure (token, HTTP error, mapping) is logged and swallowed —
  a Minet outage never blocks or rolls back visitor creation, and there is no retry.
- **Auth:** `MinetClient` first calls `app.minet.token-url` with a Basic
  `Authorization` header and a form body (`grant_type=password`, `client_id`,
  `username`, `password`), then sends `Authorization: Bearer <access_token>`.
  A fresh token is fetched per sync (no caching).
- **Request:** `POST app.minet.visitors-url` (`/ecitizen/visitors`), JSON:

| Minet field | Source |
|---|---|
| `memberNumber` | `Visitor.passportNumber` (decrypted) |
| `firstName` / `otherNames` / `lastName` | `fullName` split on whitespace: first token / middle tokens (null if none) / last token |
| `gender` | `Visitor.gender` name (`MALE`, `FEMALE`, `OTHER`) |
| `dateOfBirth`, `dateJoined` | `dateOfBirth`; `dateIn` (today if null), format `yyyy-MM-dd` |
| `emailAddress`, `primaryPhoneNumber` | `email`, `phoneNumber` |
| `residenceCountry` | `Visitor.nationality`, sent as stored |

- **Tracking flag:** `Visitor.sentToMinet` (`visitors.sent_to_minet`, boolean, not null,
  default `false`) is reserved for recording a completed sync. The column exists but
  nothing sets it yet.
- **Insurer fetch flag:** `Visitor.fetchedByInsurer` (`visitors.fetched_by_insurer`, boolean, not null,
  default `false`; migration `V202612021821` backfills existing rows to `false`) records whether the
  insurer has fetched the visitor. Nothing sets it yet.
- **Skipped:** visitors without a `certificateSerialNumber` (only set when the
  visitor is created `ACTIVE`) are not sent; a visitor activated later is not
  synced either.
- **Config:** `app.minet.*` in `application.yml` (`MinetProperties`), each value
  overridable via `MINET_*` env vars. The production URLs and credentials are the defaults in the file.
- **`sent_to_minet` flag:** `visitors.sent_to_minet` (boolean, default false) is set to `true` via
  `VisitorService.markSentToMinet` only after Minet accepted the visitor — by the auto-sync
  listener on success, and by the manual API below. A failed send leaves it unchanged.
- **Manual sync:** `POST /api/v1/visitors/minet-sync/{passportNumber}` (`ADMIN` or `CONTACT_CENTER`,
  `@PreAuthorize`) sends that visitor to Minet (same payload mapping as above), then sets
  `sent_to_minet = true` and returns `200 { visitorId, sentToMinet }`. Re-sending a visitor
  already flagged is allowed. Errors: unknown passport → `404`; visitor without a
  certificate serial number → `409` (`IllegalStateException`); Minet token/HTTP failure →
  `502` (`MinetClientException`, handled in `GlobalExceptionHandler`) with the flag untouched.

### Claim sync

Every claim created by converting a pre-authorization is pushed to Minet's inbound-claim API.

- **Trigger:** `ClaimServiceImpl.createFromPreauthorization` publishes
  `PreauthorizationConvertedToClaimEvent`; `MinetClaimSyncListener` handles it with
  `@TransactionalEventListener(AFTER_COMMIT)`. Claims created any other way are not sent
  automatically (use the resend endpoint). Failures are logged and swallowed — conversion is never
  affected and there is no automatic retry; the claim just stays `sent_to_minet = false`.
- **Request:** `POST app.minet.claims-url` (`/api/v1/claims/inbound/create`) with query
  `schemePublicId=<app.minet.inbound-scheme-id>` (env `MINET_INBOUND_SCHEME_ID`, default the production
  scheme) and the same OAuth bearer token flow as the visitor sync. JSON (`MinetClaimRequest`):

| Minet field | Source |
|---|---|
| `providerName` / `providerId` | `ServiceProvider.name` / `ServiceProvider.minetServiceProviderId` |
| `benefit` | benefit name |
| `passportNumber` | visitor passport (decrypted) |
| `claimDate` | claim `createdDate` as a `yyyy-MM-dd` date in **Africa/Nairobi** |
| `visitType` | `Outpatient` / `Inpatient` |
| `diagnosisCode` / `diagnosisDescription` | ICD-11 code / title (several joined with `; `) |
| `visitDate` | earliest invoice-item `serviceDate`, else the claim date |
| `amountClaimed` | `claimedAmount` (claim currency) |
| `invoiceNumber` / `invoiceDate` / `invoiceAmount` | invoice numbers joined with `; ` / earliest `issueDate` (else claim date) / sum of invoice `totalAmount` |
| `invoices[].service` / `invoices[].department` | the literals `Grouped Service` / `Grouped Department`, on every invoice entry |
| `claimAmountUsd` / `exchangeRate` | `claimedAmountBase` / `exchangeRate` |
| `inboundClaimReference` | the claim id |
| `inboundPreauthReference` | the pre-authorization the claim was converted from (`claims.preauthorization_id`), else null; Minet links the claim to its copy of that pre-authorization |

- **No Minet provider id:** if the claim has no service provider, or the provider has no
  `minetServiceProviderId`, nothing is sent (listener logs a warning; the resend endpoint returns `409`).
- **`sent_to_minet`:** set via `ClaimService.markSentToMinet` only after Minet accepted the claim.
  Both `ClaimService.markSentToMinet` and `VisitorService.markSentToMinet` run in `REQUIRES_NEW`
  because they are called from `AFTER_COMMIT` listeners, where a plain `@Transactional` call would
  join the already-finished transaction and its write would never be committed.
- **Resend:** `POST /api/v1/claims/{id}/minet-sync` (`ADMIN` or `CONTACT_CENTER`, `@PreAuthorize`) sends the claim
  again (allowed when already sent) and returns `200 { claimId, sentToMinet }`. Errors: unknown claim `404`;
  no provider / no Minet provider id `409`; Minet failure `502`.
- **Member lookup:** `GET /api/v1/visitors/minet/certificate/{certificateNumber}` (`ADMIN` only,
  `@PreAuthorize`) returns the visitor with that `certificate_serial_number` (input trimmed, exact match) in the
  Minet member shape: `memberNumber` (passport), `firstName`, `lastName`, `otherNames`, `gender`, `dateOfBirth`,
  `dateJoined`, `emailAddress`, `primaryPhoneNumber`, `residenceCountry` (same mapping as the visitor sync and
  Excel export, via `VisitorService.getByCertificateSerialNumber`). Unknown certificate `404`.
- **Unsent members:** `GET /api/v1/visitors/minet/unsent?limit=N` (`ADMIN` only, `@PreAuthorize`) returns a JSON
  array of up to `N` visitors with `sent_to_minet = false`, oldest `created_date` first, each in the same Minet
  member shape as the member lookup. `limit` is required and must be at least 1 (`400` otherwise). Every returned
  visitor is set to `sent_to_minet = true` in the same transaction (rows are locked, so concurrent calls never
  return the same visitor), and the next call returns the next batch. There is no acknowledgement step: if the
  caller loses a response, those visitors are not returned again.
- **Status webhook:** `POST /api/v1/webhooks/minet/claim-status` (`ADMIN` role via the normal Bearer JWT,
  `@PreAuthorize`) receives Minet's status events (`MinetClaimStatusUpdateRequest`: `eventId`,
  `inboundClaimReference`, `claimId`, `claimNumber`, `previousStatus`, `status`, `changedAt`, `comments[]`; unknown
  JSON properties ignored). The claim is the one whose id equals `inboundClaimReference` (`404` if unknown, `400` if
  missing or not a UUID). `ClaimService.applyMinetStatusUpdate` then: sets `claims.status` when `status` maps to a
  `ClaimStatus` (`ClaimStatus.fromMinet` ignores case, underscores and spaces, so `Awaiting_More_Information` and
  `FinanceRejected` both work; an unmodelled status is logged and leaves `status` unchanged); sets
  `claims.status_changed_at` from `changedAt`; and overwrites `claims.status_comments` with the comments joined by
  newlines (latest update wins, no history). All three columns are optional/nullable and also returned on
  `ClaimResponse` (`statusChangedAt`, `statusComments`). Retries/out-of-order: an event whose `eventId` equals the
  claim's `minet_last_event_id`, or whose `changedAt` is older than `status_changed_at`, is ignored; the response is
  `200 { claimId, applied }` with `applied=false`. The status name as Minet sent it is also kept in
  `claims.minet_status`.

### Claims and pre-authorizations created in Minet (Minet → Inbound)

Minet members on schemes of division `INBOUND` can be seen at facilities through Minet's own provider portal, or
keyed in by Minet staff. Minet sends those claims and pre-authorizations here, and then sends their status changes.
Package `minet`: `MinetInboundRecordController` → `MinetInboundRecordService`, which matches the record and calls
`ClaimService.importFromMinet` / `PreauthorizationService.importFromMinet` (cross-feature calls through services only).

- **Endpoints** (all `ADMIN` via the normal Bearer JWT, `@PreAuthorize`; unknown JSON properties ignored):
  - `POST /api/v1/webhooks/minet/claims`: a claim checked out (direct claim) or saved (proxy) in Minet.
  - `POST /api/v1/webhooks/minet/preauths`: a pre-authorization created in Minet.
  - `POST /api/v1/webhooks/minet/preauth-status`: a status change of a pre-authorization we hold, by
    `inboundPreauthReference` (our id). Same rules as the claim-status webhook: repeated `eventId` or older
    `changedAt` → `200 { preauthorizationId, applied: false }`. `approvedAmount` (optional) updates the approved
    amount and its dollar value.
- **Answers** for the two imports: `200 { inboundReference, created }`. Minet stores `inboundReference` as the
  record's inbound claim/preauth reference, so later status changes reach the claim-status / preauth-status webhooks.
  A re-send of a record already imported (same `minetClaimId` / `minetPreauthId`, unique among non-deleted rows)
  returns the existing id with `created=false` and changes nothing. `422` (`MinetMatchException`) when the record
  cannot be matched; the message says why, and Minet retries later. `400` for a malformed body or a `type` other
  than `DC` / `PROXY`.
- **Type:** `type` is how Minet captured the record: `DC` (direct claim, captured by the facility in Minet) or
  `PROXY` (keyed in by Minet staff). Stored as `minet_claim_type` / `minet_preauth_type` (`MinetCaptureType`).
- **Matching** (`MinetInboundRecordServiceImpl`):
  - Member → visitor by `member.passportNumber` (blind index), else by `member.membershipNumber` (the visitor
    sync uses the passport as Minet's member number). No match → `422`, with the passport masked to its last 4
    characters. Policy and insurer come from the visitor. The policy's status is not
    re-checked: Minet checked eligibility.
  - Facility → service provider by `provider.minetServiceProviderId`. When several providers (branches) share the
    id, the one whose name equals `provider.branchName` (else `provider.name`) is used. Matching ignores case,
    spaces and punctuation. No provider mapped to the id → `422`; when several share it and none is named like the
    Minet branch, the first by name (then id) is used and a warning is logged, so the claim is still imported with its Minet reference.
  - Benefit → among the visitor's benefits (`VisitorBenefitService.listAllByVisitor`), the one named `benefitName`
    (same normalisation). If none matches and the visitor has a single benefit, that one is used; otherwise `422`.
  - Diagnoses → ICD-11 codes we hold (`Icd11CodeService.findIdByCode`). Codes we do not hold are kept as text:
    `Diagnoses from Minet: …` is appended to the claim description / pre-auth service description. A pre-auth
    keeps the first matched code.
  - `visitType`: `IN…` → `INPATIENT`, `OUT…` → `OUTPATIENT` (case and punctuation ignored), otherwise null.
- **Claim import:** the claim is created `OPEN` with `source = MINET`, `sent_to_minet = true` and the Minet id, number
  and type. Each Minet invoice becomes an invoice (`InvoiceService.create`), which recalculates the claimed amount.
  Line items without a positive amount are dropped; a missing quantity is 1; a missing unit price is amount ÷
  quantity. An invoice with no positive total is skipped. Without invoices, `claimedAmount` from Minet is kept.
  Minet's status is applied last (`ClaimStatus.fromMinet`). An unmodelled one gives `SUBMITTED`, since Minet sends
  claims at check-out. `inboundPreauthReference` links the claim to our pre-authorization (if it exists) and marks
  it converted.
- **Pre-auth import:** created with `source = MINET` and round 1 (`PreauthorizationEnhancement`) holding the
  requested amount and the service lines (same line rules as invoices). Status via `MinetPreauthStatus.fromMinet`:
  - `Approved` / `AGM_Approved` / `Change_Benefit_Approved` / `Extended` → `APPROVED`
  - `Partially_Approved` → `PARTIALLY_APPROVED`
  - `Rejected` / `AGM_Rejected` / `Cancelled` / `Reversed` / `Deleted` → `REJECTED`
  - `Require_More_Information` / `Pending_Documents_Upload` → `INCOMPLETE`
  - Minet's waiting statuses (`Pending`, `Pending_Approval`, `Escalated`, …) → `PENDING`

  Statuses that say nothing about the decision (`Attached`, `LetterSent`, `Invoice_Created`, …) leave the status
  as it is. Minet's own status name is always kept in `minet_status`. A missing treatment date is today.
- **No loops:** a `MINET` claim is never sent back to Minet (`MinetClaimSyncService.syncClaim` → `409`). A `MINET`
  pre-authorization cannot be converted to a claim here (`409`), because its claim is made in Minet and imported.
- **Columns** (`V202612081539__minet_claim_and_preauth_import.sql`):
  - Both tables: `source` (`INBOUND` default / `MINET`) and `minet_status`.
  - `claims`: `minet_claim_id`, `minet_claim_number`, `minet_claim_type`.
  - `preauthorizations`: `minet_preauth_id`, `minet_preauth_number`, `minet_preauth_type`,
    `minet_last_event_id`, `status_changed_at`, `status_comments`.

### Pre-authorizations raised here (Inbound → Minet)

Every pre-authorization raised here (`source = INBOUND`) is copied into Minet, so Minet sees the same pre-auth as a
Proxy pre-authorization that skips Minet's approval workflow. The copy follows our status, and Minet staff can only
view it unless Minet turns on "Minet can act on Inbound pre-authorizations" in its pre-authorization settings. When
that is on, Minet's decisions come back through the preauth-status webhook above like any other Minet status change.

- **Outbox** (`MinetPreauthOutbox`, table `minet_preauth_sync`, `V202612091000__minet_preauth_sync.sql`): one row
  per pre-authorization (`preauth_id`). `markChanged` runs in the same transaction as the change and raises
  `change_version` (the first change inserts the row with version 1). Called after the save in
  `PreauthorizationServiceImpl.create`, `update`, `createOfflineApproval`, `submitEnhancement`, `requestDischarge`,
  `decide` and `reassignServiceProvider`. Not called by `importFromMinet` or `applyMinetStatusUpdate`, and a `MINET`
  pre-authorization is skipped, so Minet's own changes are never sent back.
- **Sender** (`MinetPreauthSyncJob` every `app.minet.preauth-sync.delay-ms`, default 15 s, batches of
  `app.minet.preauth-sync.batch-size`, default 50; `MinetPreauthSyncService`): rows with
  `change_version > sent_version` and `next_attempt_at <= now`. Each send carries the pre-authorization's full
  current state, so only the latest state matters and several changes may go as one.
  - Success → `sent_version = <the version sent>` (only if higher), `attempts = 0`. A change recorded while sending
    keeps the row due.
  - Failure (Minet unreachable or any non-2xx) → `attempts + 1`, `next_attempt_at = now + 2^(attempts-1)` minutes,
    at most 60; `last_error` keeps the message. A new change makes the row due again at once.
  - A deleted pre-authorization, or a `MINET` one, is settled (`sent_version = change_version`) without sending.
  - Off when `app.minet.preauths-url` (env `MINET_PREAUTHS_URL`) is blank.
- **Request:** `POST app.minet.preauths-url` (default
  `https://api.healthcare.minet.co.ke/api/v1/inbound-claims/inbound-preauths`, Minet's integrations service), same
  OAuth bearer token as the visitor sync. Minet answers `202` once it has recorded the change and applies it
  shortly after. A record it cannot match yet (member, benefit, provider, insurer) is retried on Minet's side for
  3 days and shown to Minet staff. JSON (`MinetPreauthExport`):

| Field | Source |
|---|---|
| `eventId` | `<preauth id>:<change_version>`; Minet ignores a repeated one |
| `inboundPreauthId` | the pre-authorization id (Minet keeps it as `inboundPreauthReference`) |
| `status` / `visitType` | `PreauthorizationStatus` / `VisitType` names |
| `requestedAmount` / `approvedAmount` / `exchangeRate` / `approvedAmountInDollars` | as stored (KES) |
| `treatmentDate` / `dischargeDate` | `yyyy-MM-dd` |
| `serviceDescription` / `decisionReason` | as stored |
| `decidedBy` / `requestedBy` | user's first and last name (else email) of `decidedBy` / `createdBy` |
| `decidedAt` / `requestedAt` / `changedAt` | ISO instants of `decidedAt` / `createdDate` / `updatedDate`; Minet ignores a `changedAt` older than the last one it applied |
| `member.passportNumber` / `member.fullName` | visitor passport (decrypted; Minet's member number) / full name |
| `provider.minetServiceProviderId` / `provider.name` | service provider |
| `benefitName` / `insurerName` | benefit name / insurer name |
| `diagnosisCode` / `diagnosisDescription` | ICD-11 code / title |
| `schemePublicId` | `app.minet.inbound-scheme-id` |

  A detail that cannot be looked up (deleted user, benefit, …) is sent as null rather than holding back the copy.

## Cellulant (Tingg) Hosted Checkout

The `cellulant` package generates a Tingg **Express hosted-checkout** payment link and can ask Tingg
for a checkout's status. It does not track payments itself; the public purchase flow
([Public Visitor Purchase](#public-visitor-purchase)) is its consumer.

- **Endpoint:** `POST /api/v1/payments/cellulant/checkout-link` (any authenticated user).
  Body `CheckoutLinkRequest`: `amount` (> 0), `currencyCode`, `accountNumber`, `msisdn`,
  `customerFirstName`, `customerLastName`, `customerEmail`, `successRedirectUrl`,
  `failRedirectUrl`, optional `description` and `merchantTransactionId` (a random UUID is
  generated when omitted; Tingg needs it unique per request). Returns
  `CheckoutLinkResponse { merchantTransactionId, paymentUrl }`; redirect the customer to `paymentUrl`.
- **How the link is built:** `CellulantCheckoutServiceImpl` assembles the Express payload
  (`merchantTransactionID`, `requestAmount`, `currencyCode`, `accountNumber`, `serviceCode`,
  `countryCode`, `MSISDN`, customer fields, redirect URLs, `paymentWebhookUrl`,
  `requestDescription` when given), `CellulantPayloadEncryptor` encrypts it, and the URL is
  `<checkout-url>?accessKey=…&params=<encrypted>&countryCode=…`. Encryption is AES-CBC
  (PKCS#5 padding); key = first 32 hex chars of SHA-256(`secret-key`), IV = first 16 hex chars of
  SHA-256(`iv-key`); the ciphertext is base64-encoded twice (Tingg's reference algorithm).
- **Config:** `app.cellulant.*` (`CellulantProperties`), overridable via `CELLULANT_*` env vars:
  `CHECKOUT_URL` (defaults to the sandbox redirect URL; production is
  `https://checkout.tingg.africa/express/checkout`), `SERVICE_CODE`, `ACCESS_KEY`, `SECRET_KEY`,
  `IV_KEY`, `COUNTRY_CODE` (default `KE`), `WEBHOOK_URL` (required by Tingg; without it checkout fails with `invalid callback_url`). Credentials have **no defaults** in
  `application.yml` and must be supplied through the environment. If any of these
  (other than the checkout URL and country code defaults) is blank the endpoint returns `409` ("Cellulant checkout is not configured").
- **Status query:** `CellulantCheckoutService.queryPaymentStatus(merchantTransactionId)` →
  `CellulantStatusClient` calls Tingg's Custom Checkout API: `POST <api-url>/oauth/token`
  (`client_credentials`, token valid ~2 minutes so one is fetched per call) then
  `POST <api-url>/requests/query-status` with `merchantTransactionID` + `serviceCode`. Result is a
  `CellulantPaymentStatus` (`requestStatusCode`, `requestAmount`, `requestCurrencyCode`,
  `checkoutRequestId`, `paymentReference`); `178`/`183` mean paid. Config: `CELLULANT_API_URL`
  (default the sandbox `.../approval/checkout-translation-service/custom`), `CELLULANT_CLIENT_ID`,
  `CELLULANT_CLIENT_SECRET`, `CELLULANT_VERIFY_CALLBACKS` (default `true`). Failures raise
  `CellulantClientException` (→ 502). Not verified against Tingg's live API: the docs present
  it as a Custom Checkout endpoint, so confirm an Express-only merchant can call it.
- **Not used:** `ApiKey` and `PaymentOptionCode`.

## Public Visitor Purchase

The `publicpurchase` package lets a visitor buy cover for themselves with no login: they register
(a `PENDING` visitor is created), pay through Cellulant, and the visitor becomes `ACTIVE` on confirmed
payment, which triggers the existing certificate email. Contract used by the VMIP `/purchase` page.

- **Endpoints** (all `permitAll` in `SecurityConfig`, no JWT, no CSRF; CORS is configured at the nginx proxy):
  - `POST /api/v1/public/purchase/eta-check` `{passportNumber, nationality}` → `{status: PAID|NOT_FOUND, etaReference?}`.
    EAC nationalities (`BDI COD KEN RWA SOM SSD TZA UGA`) return `PAID` without a lookup. Source failure → `503`;
    never `PAID` on error.
  - `POST /api/v1/public/purchase/applications` — multipart: `application` (JSON `PurchaseApplicationRequest`),
    `passportBioPage` (JPEG/PNG/PDF), `facePhoto` (JPEG/PNG), each ≤ 5 MB, type checked by magic bytes.
    → `201 {applicationId, reference (VIS-nnnnnn), status: PENDING_PAYMENT, amount, currency}`.
    Errors: `400` validation, `409` passport already registered, `413` file too large, `415` bad type, `503` eTA down.
  - `POST /api/v1/public/purchase/applications/{id}/payment` → `{checkoutUrl, chargedAmount, chargedCurrency,
    exchangeRate}`. The price (USD) comes from the application and is **converted at a fixed rate**
    (`app.public-purchase.exchange-rate`, env `PUBLIC_PURCHASE_EXCHANGE_RATE`, default `130.00` KES per USD; there is no exchange-rate
    API for purchases, so update it when the rate moves) into `app.public-purchase.payment-currency` (default `KES`; Tingg only
    accepts the currencies enabled for the merchant's country, `USD` fails for `KE`) before the checkout link is requested, rounded to
    2 dp half-up; the visitor sees `chargedAmount`/`chargedCurrency` at Tingg. A missing or non-positive rate → `409` and no attempt is
    created. If payment currency = price currency there is no conversion (rate 1). `404` unknown, `409` already paid or expired. Each call
    creates a new `PurchasePaymentAttempt` with its own rate; the callback amount check uses that attempt's charged amount/currency
    (older attempts without them fall back to the application price).
  - `GET /api/v1/public/purchase/applications/{id}/payment-status` → `{status: PENDING|PAID|FAILED, reference,
    amount, currency, paymentReference?}`; no personal data. `FAILED` = latest attempt failed or the application expired.
  - `POST /api/v1/public/purchase/payments/callback` — Cellulant's payment notification (not called by the browser).
  - `GET /api/v1/public/purchase/payment-result/{success|fail}` — static HTML pages the visitor lands on after the Tingg checkout
    (the success page says the payment is being confirmed; it does not prove payment). Any other outcome → `404`.
    Replies in Tingg's ack format: `183` processed, `180` not processed.
- **Server-side rules** (`PublicPurchaseServiceImpl.validate`): `KEN` rejected; passport `^[A-Z0-9]{6,12}$` (upper-cased);
  passport expiry ≥ `dateIn` + 6 months; `dateOfBirth` ≥ 1900-01-01 and past; `dateIn` ≥ today (Africa/Nairobi);
  `dateOut` > `dateIn` (plus the minimum 1-day cover rule in `VisitorServiceImpl`; no maximum); E.164 phones; gender `MALE|FEMALE`;
  reason for travel in `TOURISM BUSINESS FAMILY CONFERENCE STUDY OTHER`. Non-EAC nationals: the eTA is re-checked server-side;
  with `app.public-purchase.eta.enforce=true` `NOT_FOUND` → `400` and nothing is saved, but enforcement is **off by default**
  (the result is only recorded in `etaReference`, and an eTA source outage is ignored). EAC nationals (other than Kenya) are exempt from the eTA only,
  not from insurance: they buy cover like anyone else. Only `KEN` is rejected.
- **Premium:** flat for the stay, by whole years on `dateIn`: `< 18` → `app.public-purchase.minor-premium` (22), else
  `adult-premium` (44), currency `app.public-purchase.currency` (USD). The client never sends a price.
- **Passport scan (prefill):** `POST /api/v1/public/purchase/passport-scan` (multipart part `passportBioPage`: JPEG/PNG/PDF ≤ 5 MB, public)
  → `{found, valid, documentNumber, nationality, issuingState, dateOfBirth, expiryDate, sex (M|F|X), surname, givenNames, mrz}`.
  Nothing is stored. `PassportImageLoader` decodes the image (PDF: first page at 300 DPI via PDFBox; refuses > 40 MP), crops the bottom
  40% / 28% / 20%, grayscales, scales to 2200 px wide and stretches contrast; `TesseractCliOcrEngine` runs the `tesseract` CLI on each
  crop (`--psm 6`, MRZ character whitelist) until `MrzParser` (port of the frontend `mrz.ts`: OCR confusion fixes, ambiguous
  passport-number characters resolved by check digit) yields a check-digit-valid MRZ, else the best partial reading, else
  `found=false` (still `200`). `valid=true` means the number, DOB and expiry check digits passed; the form may then send `mrz`
  back as `passportMrz` with `passportVerified=true`. Errors: `429` over `max-scans-per-minute` per client IP
  (`request.getRemoteAddr()`; behind a proxy set `server.forward-headers-strategy`), `503` when Tesseract is missing, times out
  or all `max-concurrent` slots stay busy, `400`/`415` for a bad upload. The Dockerfile runtime image installs
  `tesseract-ocr` + English data. Config (`app.public-purchase.ocr.*`): `TESSERACT_PATH` (default `tesseract`),
  `PUBLIC_PURCHASE_OCR_TIMEOUT` (`PT20S`), `PUBLIC_PURCHASE_OCR_MAX_SCANS_PER_MINUTE` (10), `PUBLIC_PURCHASE_OCR_MAX_CONCURRENT` (2).
- **Passport MRZ:** `passportVerified=true` requires `passportMrz`; `MrzVerifier` re-parses it (one or two 44-char lines; document-number, DOB and expiry check digits, composite ignored; ICAO country codes such as `D<<` map to ISO) and it must
  agree with passport number (first 9 chars), nationality, DOB, expiry and sex, else `400`. `passportVerified=false` is accepted and
  stored as `Visitor.passportVerified=false` for manual review (an unverified EAC claim bypasses the eTA check).
- **Data:** `Visitor` gains `passportExpiryDate` and `passportMrz` (encrypted), `passportVerified`, `passportBioPageUrl`,
  `locale` and `source` (`ADMIN` default | `PUBLIC_PURCHASE`, enum `VisitorSource`). `PurchaseApplication`
  (`purchase_applications`: `visitorId` (ID only), `reference`, `amount`, `currency`, `status`, `expiresAt`, `paidAt`,
  `paymentReference`) and `PurchasePaymentAttempt` (`purchase_payment_attempts`: `applicationId`, `merchantTransactionId`
  (unique, sent to Tingg), `status`, `checkoutUrl`, `providerReference`, `rawCallback`, and the charge: `amount`, `currency`, `exchangeRate`). `applicationId` is the
  application row id and stays stable across retries.
- **Files:** stored through `DocumentService.storeVisitorFile` as `documents` rows with owner `VISITOR` and type
  `FACE_PHOTO` / `PASSPORT_BIO_PAGE`; `Visitor.facePhotoUrl` / `passportBioPageUrl` hold `/api/v1/documents/{id}/content`.
  Reading them back requires `ADMIN` or `CONTACT_CENTER`.
- **Statuses and transitions:** `PurchaseApplicationStatus` `PENDING_PAYMENT → PAID | EXPIRED`;
  `PaymentAttemptStatus` `PENDING → PAID | FAILED`; visitor `PENDING → ACTIVE` through
  `VisitorService.updateVisitorStatus` on confirmed payment (publishes `VisitorStatusChangedEvent`, so the certificate
  email goes out after commit). `VisitorService.createPendingForPublicPurchase` creates the `PENDING` visitor (no
  certificate serial until activation) and publishes `VisitorCreatedEvent`, so the insurer's policy token is consumed at creation.
- **Callback handling (`handleCallback`):** idempotent per attempt; the application row is locked. With
  `app.cellulant.verify-callbacks=true` (default) the payload is **not trusted**: status, amount and currency are re-queried from
  Tingg (`queryPaymentStatus`); if that fails the reply is `180` so Tingg retries. A paid status must match the application amount
  and currency, else the attempt is `FAILED` and the reply is `180`. On success: attempt `PAID`, application `PAID`,
  `Visitor.paymentReference` / `premiumAmountPaid` recorded, visitor `ACTIVE`. Failed statuses (`99 101 102 129 179 180`) mark
  the attempt `FAILED` and leave the visitor `PENDING` so the visitor can retry. A payment for an expired application is
  rejected and one for an already-paid application is logged; both need a manual refund.
- **Duplicate passport / resume:** an unpaid `PENDING_PAYMENT` application for the same passport is replaced (old application
  `EXPIRED`, old visitor soft-deleted, which restores the token and frees the partial unique passport index); any other existing
  visitor with that passport → `409`. Repeat travellers whose earlier visitor is not deleted stay blocked in v1.
- **Expiry:** `PurchaseApplicationExpiryJob` (`@Scheduled`, `app.public-purchase.expiry-job-interval`, default `PT15M`; disable with
  `app.public-purchase.expiry-job.enabled=false`) expires `PENDING_PAYMENT` applications past `expiresAt`
  (`app.public-purchase.application-expiry`, default `PT24H`) and soft-deletes their visitors via `VisitorService.delete`
  (publishes `VisitorDeletedEvent`, restoring the quota).
- **eTA source:** `EtaVerificationClient` (interface). The only implementation is `StubEtaVerificationClient`. By default
  (`app.public-purchase.eta.simulate=true`, `PUBLIC_PURCHASE_ETA_SIMULATE`) it **simulates** a paid eTA (`SIM-ETA-<passport>`) for every
  passport, for demos until a real eTA API exists. With simulation off, only passports in `stub-paid-passports`
  (`PUBLIC_PURCHASE_ETA_STUB_PAID_PASSPORTS`) are paid and the rest are `NOT_FOUND`. `PUBLIC_PURCHASE_ETA_ENFORCE` (default `false`)
  decides whether a missing eTA blocks purchase. Before going live, add a real client bean and set enforce to `true`.
- **Insurer assignment (round robin):** by default every insurer in the system that has a policy takes part: public purchases rotate over
  them (ordered by insurer id), each new application going to candidate `applications-so-far % n` (counted from `purchase_applications`,
  so it survives restarts and works across instances); the visitor's insurer is that policy's insurer. An insurer with no policy
  tokens left is skipped; if all are exhausted the purchase fails with `409` "No insurer has available policies left", and with no
  insurers/policies at all `409` "Public purchase is not configured". `PUBLIC_PURCHASE_POLICY_IDS` (comma-separated) optionally
  restricts the rotation to those policies (`PUBLIC_PURCHASE_POLICY_ID` is the single-policy form). With one candidate there is no
  rotation. Concurrent requests can occasionally pick the same insurer (the counter is not locked).
- **Config / env vars:** `PUBLIC_PURCHASE_POLICY_IDS` / `PUBLIC_PURCHASE_POLICY_ID` (optional; restrict the round robin, see above), `PUBLIC_PURCHASE_BASE_URL` (public https base URL of this backend, default
  `https://api-dev.kenyacares.minet.co.ke`; Tingg redirects the visitor to `{base}/api/v1/public/purchase/payment-result/success` or
  `/fail`, small static HTML pages served by `PaymentResultController`; Tingg's card form returned 403 for an `http://localhost`
  return URL), `PUBLIC_PURCHASE_APP_URL` (target of the Continue button on those pages, default
  `https://app.inboundtravelhealthinsurance.ke/login`), `PUBLIC_PURCHASE_ADULT_PREMIUM`, `PUBLIC_PURCHASE_MINOR_PREMIUM`,
  `PUBLIC_PURCHASE_CURRENCY` (price currency), `PUBLIC_PURCHASE_PAYMENT_CURRENCY` (charged currency, default `KES`), `PUBLIC_PURCHASE_EXCHANGE_RATE` (fixed KES per USD, default `130.00`), `PUBLIC_PURCHASE_PAYMENT_PHONE` (**temporary** stand-in phone sent to Tingg instead of the visitor's, default `254700000000`, because Tingg's card form refused non-Kenyan numbers; set empty to send the visitor's own), `PUBLIC_PURCHASE_APPLICATION_EXPIRY`, `PUBLIC_PURCHASE_EXPIRY_JOB_INTERVAL`,
  `PUBLIC_PURCHASE_ETA_STUB_PAID_PASSPORTS`, plus the `CELLULANT_*` settings above (`CELLULANT_WEBHOOK_URL` must be
  `https://<host>/api/v1/public/purchase/payments/callback`).
- **Not implemented yet:** per-IP rate limiting / CAPTCHA on these anonymous endpoints; the real eTA client; fallback status
  polling against Tingg when the webhook is lost; Minet sync for visitors activated after creation (the sync listener only
  runs on `VisitorCreatedEvent` and skips visitors without a certificate serial); localized emails by `locale`.

## OTP (Point-of-Service Verification)

The `otp` package issues six-digit email codes used to confirm a visitor's
identity at the point of service (e.g. at a hospital reception), via two
endpoints:

- `POST /api/v1/otps/send` (`SendOtpRequest`: `email`, `serviceProviderId`,
  optional `visitorId`) — generates a code and emails it. Returns `202 Accepted`.
  A supplied `visitorId` is validated (`404` if unknown) and stored on the OTP.
- `GET /api/v1/otps` — paged list (`page`, `size`; default `Pageable`) of **all**
  OTPs, newest first (`created_date desc`; any `sort` param is ignored). Each item
  (`OtpListItemResponse`): `passportNumber`, `visitorName`, `email`, `serviceProviderName`,
  `otp`, `createdTime`, `expiryTime`. Includes used/superseded (soft-deleted) OTPs
  via a native query that bypasses `@SQLRestriction`. `passportNumber`/`visitorName`
  are `null` for OTPs without a `visitorId` (sent before it was tracked). Names are
  resolved through `VisitorService.identitiesByIds` and
  `ServiceProviderService.namesByIds`. **Restricted to `ADMIN` and
  `CONTACT_CENTER`** (`SecurityConfig`; other roles get `403`) because it
  exposes plaintext codes. `send`/`verify` access is unchanged.
- `POST /api/v1/otps/verify` (`VerifyOtpRequest`: `email`, `serviceProviderId`,
  `otp`) — checks the code. Returns `200 OK` on success.

Design notes:
- `Otp` extends `BaseEntity` and is **deliberately standalone** — no FK to
  `Visitor`/`User` (`visitorId` is an optional ID-only reference, nullable column
  `visitor_id`). Columns are `otp` (stored **unhashed** — the code is
  low-entropy and short-lived, so hashing adds little), `expiryTime`, `email`,
  and `serviceProviderId` (validated against `ServiceProviderService.exists`,
  but not otherwise related to the entity).
- Codes expire 10 minutes after generation; verifying a code past that returns
  a distinct `"Otp expired"` message. A wrong code or no matching record both
  return a generic `"Invalid otp"` message, so a caller can't distinguish
  "no OTP was ever sent" from "you guessed wrong" (both `409`, via
  `IllegalStateException`, same as the rest of the API's conflict cases).
- **Invalidation reuses the existing soft-delete convention** rather than a
  new status column: a successfully verified OTP, and any OTP superseded by a
  resend for the same `(email, serviceProviderId)` pair, is deleted via
  `OtpRepository.delete(...)`, which — like every other entity in this
  codebase — triggers `@SQLDelete` (`deleted = true`) instead of a hard
  delete, so `@SQLRestriction("deleted = false")` makes it invisible to
  subsequent lookups.
- Lookups (both invalidating a prior code on resend, and matching a code on
  verify) are scoped to `(email, serviceProviderId)` together, not `email`
  alone — a visitor could plausibly have a live code at two different service
  providers at once, and codes shouldn't cross between them.
- **Sending follows the `AFTER_COMMIT` event pattern** used by
  `VisitorActivatedNotificationListener`: `OtpServiceImpl.send()` persists the
  `Otp` row and publishes `OtpGeneratedEvent`; `OtpNotificationListener`
  (`@TransactionalEventListener(phase = AFTER_COMMIT)`) sends the email via
  `EmailService` afterward, so a slow/unreachable mail server can never roll
  back the OTP row. Failures are caught and logged, never propagated.
- Every OTP email is **CC'd** (visible) to `app.mail.otp-cc` (env `OTP_CC`,
  default `inbound.travel@minet.co.ke`). This applies only to this
  service-provider OTP (preauth/claims), not the mobile visitor login OTP.
- The sending mailbox is **not** derived from the visitor/policy (the `Otp`
  entity has no path to an `Insurer`). It's resolved via
  `OrganizationService.getEntityById` from a fixed organization id
  (`app.mail.system-admin-id`, env `SYSTEM_ADMIN_ID`, required — also used by
  `VisitorOtpNotificationListener`) — `Organization`
  carries `host`/`port`/`notificationEmail`/`notificationEmailPassword`
  directly, so this reads the mailbox straight off that entity rather than
  hopping through `Insurer` (unlike
  `VisitorActivatedNotificationListener.resolveMailSettings`, which is handed
  an `Insurer` already resolved from the visitor's policy and has no
  organization id to look up). Falls back to the global `MailProperties`
  mailbox when the organization's SMTP fields aren't fully configured, or
  when no organization matches the id (`ResourceNotFoundException` from
  `getEntityById` is caught, not propagated). The id is hardcoded in source
  rather than externalized to configuration — a known tradeoff, accepted for
  now, that ties this behavior to whichever environment's database has a
  matching organization row.
- No rate limiting or max-attempts/lockout policy exists yet (no such
  infrastructure — no Bucket4j/Resilience4j, no `@Scheduled` jobs — exists
  anywhere else in this codebase either); this was explicitly deferred rather
  than added speculatively.
- Expired rows are not purged by a scheduled job; they're simply excluded from
  matches by the expiry-time check in `OtpServiceImpl.verify` and superseded
  by later resends, and accumulate in the table over time (same tradeoff as
  every other soft-deleted entity in this codebase).
- **Intentionally separate from Mobile Visitor Login (below)**: both features
  send a six-digit code to an email address, but they serve different callers
  (a service-provider-facing point-of-service check vs. a visitor's own mobile
  app login) with different scoping (`(email, serviceProviderId)` vs. `email`
  alone) and different consequences on success (no token issued here vs. a
  JWT issued there). They deliberately use separate `Otp`/`VisitorOtp`
  entities and tables rather than a shared, purpose-flagged one — see the
  "Design notes" under Mobile Visitor Login for why.

## Mobile Visitor Login (Email OTP)

The `mobileauth` package lets a visitor log into the mobile app using only
their registered email — no password exists for visitors, since visitor
accounts are always system-provisioned from an existing `Visitor` record
(created by staff via the `visitor` package) and never self-registered, so a
persistent, visitor-chosen credential would be unnecessary attack surface.
Two endpoints:

- `POST /api/v1/mobile/auth/otp/request` (`RequestVisitorOtpRequest`: `email`)
  — generates a code and emails it if `email` matches a `Visitor`. Always
  returns `202 Accepted`, whether or not a match was found (see "No
  enumeration" below).
- `POST /api/v1/mobile/auth/otp/verify` (`VerifyVisitorOtpRequest`: `email`,
  `otp`) — checks the code and, on success, issues a visitor-specific
  access/refresh token pair (`VisitorTokenResponse`, shaped like
  `auth.dto.TokenResponse`). Returns `200 OK` on success, `409 Conflict` on
  any failure.

Design notes:
- **Deliberately not built on `/auth/login` or the `user`/`User` table.**
  `JwtAuthenticationFilter` builds its `AuthenticatedUser` principal purely
  from JWT claims (`sub`, `organizationId`, `role`) and never loads a `User`
  row from the database, so nothing in the filter chain requires the
  authenticated principal to be `User`-backed. The visitor token is minted
  directly from the `Visitor` entity (`JwtTokenProvider.createVisitorAccessToken`/
  `createVisitorRefreshToken`, a separate method pair from the existing
  `createToken(User, ...)` path, so staff token minting for
  ADMIN/INSURER_USER/PROVIDER_USER is untouched). Claims: `sub` = visitor id,
  `visitorId` = visitor id, `passportNumber` = `Visitor.passportNumber`
  (`JwtTokenProvider.CLAIM_PASSPORT_NUMBER`), `role` = the literal string
  `"VISITOR"` (not added to `user.Role`, which stays staff-only) — `JwtAuthenticationFilter` already
  builds `ROLE_<claim>` generically, so `hasRole("VISITOR")` works on future
  visitor-only endpoints without further filter changes.

Visitor self-service (`mobile.VisitorSelfServiceController`, `VISITOR` only
via `SecurityConfig`):
- `GET /api/v1/mobile/me/claims` → `Page<ClaimResponse>`
  (`ClaimService.listByVisitor(visitorId, Pageable)`)
- `GET /api/v1/mobile/me/preauthorizations` → `Page<PreauthorizationResponse>`
  (`PreauthorizationService.listByVisitor(visitorId, Pageable)`)

Both default to `createdDate` descending (overridable with `page`/`size`/`sort`).
The visitor is always the token's `sub` — there is no visitor-id parameter, so
a visitor can only read their own records. Conversely `SecurityConfig`
restricts `/api/v1/claims/**` and `/api/v1/preauthorizations/**` (including
their `/documents` sub-resources) to the staff roles `ADMIN`, `INSURER_USER`,
`PROVIDER_USER`, `CONTACT_CENTER`; before this, a visitor token fell through
`anyRequest().authenticated()` and `GET /api/v1/claims` returned every claim.
- **Deliberately not a generalization of the `otp` package** — see the note
  under OTP (Point-of-Service Verification) above. `Otp` hardcodes
  `serviceProviderId` as non-nullable with no purpose discriminator;
  retrofitting it would touch already-shipped provider-facing endpoints for
  an unrelated use case. `VisitorOtp` is `Otp`'s shape minus
  `serviceProviderId`, in its own `visitor_otps` table.
- **Visitor email lookup**: `visitors.email` is AES-encrypted
  (`EncryptedStringConverter`) and can't be queried by value directly, same as
  `passportNumber`. A parallel deterministic HMAC blind-index column,
  `emailHash` (`Visitor.emailHash`, populated via `BlindIndexService.hmac` on
  create/update, same as `passportNumberHash`), backs
  `VisitorRepository.findFirstByEmailHashOrderByCreatedDateDesc` /
  `VisitorService.findByEmail`. Unlike passport number, email is **not**
  treated as unique per visitor — `emailHash` has no unique constraint,
  and the repository method returns the most recently created match, since
  nothing else in the `visitor` package enforces email uniqueness.
- **No enumeration**: `requestOtp` silently no-ops (still `202`) when the
  email doesn't match any visitor, and `verifyOtp` returns the same generic
  `"Invalid or expired code"` message (`409`, via `IllegalStateException`)
  whether the code was wrong, expired, never issued, or the matching visitor
  has since been deleted — a caller can't distinguish "this email isn't
  registered" from "you guessed wrong," since this endpoint (unlike
  `/otps/verify`) issues an identity-bearing token on success.
- **Resend cooldown**: a lightweight 60-second minimum interval between OTP
  sends to the same email (checked against the prior `VisitorOtp`'s
  `createdDate`, `MobileAuthServiceImpl.RESEND_COOLDOWN`) — the only
  throttling added, no new dependency, consistent with the `otp` package
  having none at all.
- Codes expire 10 minutes after generation and are invalidated via the same
  soft-delete-on-`delete()` convention as `Otp`. Sending follows the same
  `AFTER_COMMIT` event pattern (`VisitorOtpGeneratedEvent` /
  `VisitorOtpNotificationListener`, mirroring `OtpNotificationListener`
  exactly, including the sender-mailbox resolution logic).
- `/api/v1/mobile/auth/**` is `permitAll` in `SecurityConfig` (alongside
  `/api/v1/auth/**`), since a visitor has no credentials yet at the point they
  call these endpoints. Any future visitor-only endpoints (e.g. "my policy" on
  mobile) should require `hasRole("VISITOR")` and stay behind
  `anyRequest().authenticated()`.

## Premium Receipt (Singleton Levy Rates)

The `premiumreceipt` package holds the levy rates applied when computing a
policy's premium: `totalPremium` (flat
base rate, `BigDecimal`, see below), `pcfLevy`, `insurancePremiumLevy`,
`trainingLevy` (percentages expressed as `0`–`1`
fractions), and `stampDuty` (a flat `BigDecimal` amount, not a percentage).
Two endpoints, both under `/api/v1/premium-receipts` (no `{id}` path
variable):

- `GET /api/v1/premium-receipts` — any authenticated user.
- `PATCH /api/v1/premium-receipts` — `ADMIN` only (`@PreAuthorize`), partial
  update: only non-null fields in `PremiumReceiptPatchRequest` are applied,
  matching the `Organization` PATCH convention.

Design notes:
- **Exactly one row ever exists, and there is no `POST`/`DELETE` endpoint.**
  A Flyway migration (`V202608302028__create_premium_receipts.sql`) creates
  the table together with a unique expression index
  (`CREATE UNIQUE INDEX one_row_only ON premium_receipts ((true))`), so a
  second row can never be inserted even by future/manual SQL. A second
  migration (`V202608302029__seed_premium_receipt.sql`) inserts the single
  row with a hardcoded UUID
  (`PremiumReceiptServiceImpl.SINGLETON_ID = 00000000-0000-0000-0000-000000000001`)
  instead of relying on `BaseEntity`'s `@UuidGenerator`. GET/PATCH always
  fetch by that fixed constant — no create-or-lookup branching needed.
- Percentage fields are validated with `@DecimalMin("0")`/`@DecimalMax("1")`;
  `totalPremium`/`stampDuty` with
  `@DecimalMin("0")` only, since they're amounts, not fractions.
- **Flat premium.** `totalPremium` (USD 44) is charged to every visitor
  regardless of age. The earlier age tiers (`V202609081352__premium_receipt_age_tiers.sql`,
  `V202610261654__premium_receipt_two_age_tiers.sql`) were removed by
  `V202610270955__premium_receipt_flat_rate.sql`, which dropped `minor_premium`
  and reset the singleton row's `total_premium` to 44. `PremiumReceiptService
  .calculateTotalPremium()` takes no arguments; the only caller is
  `VisitorActivatedNotificationListener`, when building the activation
  email's premium receipt PDF. `PATCH` no longer accepts `minorPremium`.

## Claims Reports

The `report` feature provides claim receipts and service-provider claims
reports in PDF, Excel, and JSON formats. It has **no new tables** — all data
is assembled from existing claim, invoice, visitor, benefit, and provider
entities through their respective service interfaces.

### Claim Receipt (PDF)

A per-claim itemized receipt available as PDF or JSON. Emphasis on submitted
claims since they carry invoice information and line items.

- **Endpoints**: `GET /api/v1/reports/claims/{claimId}` (JSON),
  `GET /api/v1/reports/claims/{claimId}/pdf` (PDF download)
- **Content**: claimant details (name, passport, nationality, travel dates),
  benefit name, service provider name, diagnoses, procedures, and a
  consolidated invoices table with service name, department, quantity, unit
  price, and amount — all in KES. Claim ID (UUID) and FX conversion details
  are deliberately omitted from the receipt.
- **Rendering**: Thymeleaf template (`templates/report/claim-receipt.html`)
  to HTML, then HTML to PDF via `openhtmltopdf` — the same pipeline as the
  policy certificate. Table-based layout with absolute `pt` units for
  renderer compatibility.
- **Assembly**: `ReportServiceImpl` resolves display names through
  cross-feature services: `BenefitService.namesByIds`,
  `ServiceProviderService.getById`, `Icd11CodeService.getById`,
  `ProcedureService.getById`, `MedicalServiceService.getById` (for service
  name and department name). Missing references are silently skipped or
  shown as "Unknown".

### Service Provider Claims Report

A summary report of all claims for a given service provider, available as
paginated JSON (for UI tables), PDF, or Excel.

- **Endpoints**:
  - `GET /api/v1/reports/service-providers/{providerId}/claims` —
    paginated JSON with optional `status`, `dateFrom`, `dateTo` query params
  - `GET /api/v1/reports/service-providers/{providerId}/claims/pdf` —
    full report as PDF
  - `GET /api/v1/reports/service-providers/{providerId}/claims/excel` —
    full report as XLSX (single Claims sheet)
- **Summary**: total claims, total claimed amount (KES), total approved
  amount (KES). Aggregate queries use `COALESCE(:param, column)` for
  optional filters to avoid PostgreSQL type-inference errors with nullable
  JPQL parameters.
- **Claims table**: status, date, visitor name, benefit name, claimed
  amount, approved amount. No claim ID (UUID) column.
- **Excel**: Apache POI, single Claims sheet with styled headers and
  currency formatting. No separate summary sheet.
- **PDF**: A4 landscape, summary bar at top, claims table below. No
  status/count breakdown table, no footer.
- **Access**: all authenticated roles (USER, ADMIN, AGENT, PROVIDER_USER,
  INSURER_USER).

### Visitor Excel Export

- **Endpoint**: `GET /api/v1/reports/visitors/excel` — XLSX download
  (`visitors-report.xlsx`, single `Visitors` sheet).
- **Columns**: Visitor Name, Gender, Date of Birth (`yyyy-MM-dd`; blank when unknown), Age (numeric cell: age at the travel start date `dateIn`, the age used for the premium
  tier, i.e. `Visitor.age`; blank when unknown), Passport Number, Nationality, Travel
  Dates (`yyyy-MM-dd to yyyy-MM-dd`, from `dateIn`/`dateOut`), Email,
  Telephone, Insurer Name (resolved via `InsurerService.namesByIds`),
  Created Date (visitor `createdDate`, UTC, `dd MMM yyyy HH:mm`).
- **Optional filters**: `insurerId`, `status` (`VisitorStatus`; unknown value
  → 400), `dateFrom`/`dateTo` (inclusive, applied to `dateIn`). Rows are
  ordered by `dateIn` descending (name/passport are encrypted so cannot be
  sorted in SQL). Backed by `VisitorService.listForExport` (JPA
  `Specification`; the repository now extends `JpaSpecificationExecutor`).
- **Access**: any authenticated user, but `INSURER_USER` is always scoped to
  their own insurer (the `insurerId` param is ignored; no linked insurer →
  header-only sheet). ADMIN may export all or filter by insurer. Contains
  decrypted PII (passport, email, phone).

## Member Statement Report

A per-member report — benefit allocation/utilization/balance plus a
transaction listing of the member's claims — with two endpoints, both
resolving the member by `passportNumber` (mirrors the visitor lookup
convention):

- `GET /api/v1/member-statements?passportNumber=…` → `MemberStatementResponse`
  (JSON). Returns the member's full, all-time transaction history — no date
  filtering.
- `GET /api/v1/member-statements/export?passportNumber=…&fromDate=…&toDate=…&exportType=PDF|EXCEL`
  → the same statement rendered as a file download (`Content-Disposition:
  attachment`). `fromDate`/`toDate` are required and scope which
  **transaction rows** are included; `fromDate` after `toDate` is rejected
  with `400`.

Composed entirely from existing feature services (`VisitorService`,
`VisitorBenefitService`, `PolicyService`, `ClaimService`, `BenefitService`,
`ServiceProviderService`) — the feature has no entity or table of its own.

- **Benefit summary** (`MemberStatementResponse.benefits`) is exactly
  `VisitorBenefitService.listAllByVisitor(visitorId)` — the same
  `limitAmount`/`utilizedAmount`/`balance` fields described under
  [VisitorBenefit](#core-insurance-flow) — reused as-is. It always reflects
  the member's **all-time** standing: the export's `fromDate`/`toDate` never
  affects it, only the transaction list below it.
- **Transactions** (`MemberStatementResponse.transactions`) are built **one
  row per `Claim`**, sourced entirely from the claim itself — deliberately
  not from `Invoice`. `transactionDate` = `claim.createdDate` (converted to
  `LocalDate` via UTC), `amount` = `claim.claimedAmount`; `benefitName`/
  `serviceProviderName` are resolved from the claim's `benefitId`/
  `serviceProviderId`. This means the transaction total always agrees with
  the benefit summary's `utilizedAmount` — both range over the same claims,
  but the transaction `amount` is in the claim's own currency
  (`claim.claimedAmount`) while `utilizedAmount` is in USD
  (`claim.claimedAmountBase`) (see
  [VisitorBenefit](#core-insurance-flow)). Invoices were deliberately left
  out: `Invoice.claimId` and `Claim.invoiceIds` are kept in sync by
  `attachInvoice()` (which updates both the FK and the join table), and
  `ClaimResponse` reads invoices from `invoices.claim_id` (source of truth).
  The transaction list uses claim-level `claimedAmount` for simplicity and
  consistency with the benefit summary's `utilizedAmount`. On export, rows are filtered to
  `transactionDate` within `[fromDate, toDate]` inclusive.
- `ServiceProviderService.namesByIds(Collection<UUID>)` was added (mirroring
  `BenefitService.namesByIds`) so provider names resolve in one batched call
  across a member's claims rather than per-row; `ClaimService.listByVisitor(UUID)`
  was added the same way, backed by a new `ClaimRepository.findAllByVisitorId`.
- **Excel export** (`MemberStatementExcelWriter`) builds the workbook with
  Apache POI using the same plain-cells convention as
  `ProcedureUploadWorkbooks` (no styling/formulas/auto-sizing) — a header
  block (member name/number), the transaction table (or a
  "No member statement transaction data found" row when empty, matching the
  legacy export this replaces), then the benefit summary table. The legacy
  export's "INVOICE NUMBER" column is dropped — there's no invoice backing a
  row anymore (see above).
- **PDF export** (`MemberStatementPdfRenderer`) uses the same
  Thymeleaf-to-openhtmltopdf pipeline as `PolicyDocumentRenderer`
  (`templates/member-statement.html`), decoupled the same way — the renderer
  only lays out data it's handed, all fan-in happens in
  `MemberStatementServiceImpl`.
  - The masthead text "MINET KENYA INSURANCE BROKERS" is a fixed constant in
  both renderers, not resolved per-insurer — Minet is the broker operating
  this system for every member regardless of which insurer underwrites their
  policy, so this is a masthead, not a per-member field.

## USSD Provider Panel (Find Hospital)

The USSD "Find Hospital" feature lets travellers search for in-network
healthcare providers by **county**, by **town** (the provider organization's
`city`) or by **nearest tourist attraction**. Provider data comes from the
`service_providers` table (the `serviceprovider` feature) — every service
provider registered in the system is listed. There is no separate type flag,
so all `ServiceProvider` rows are treated as hospitals.

**Data source:**

- `ServiceProvider.county` (column `service_providers.county`, added by
  migration `V202609211510`) is what the search matches on. It is required on
  `ServiceProviderRequest` (`@NotBlank`) and, for `SERVICE_PROVIDER`-type
  organizations, on `OrganizationRequest` (enforced in
  `OrganizationServiceImpl`); the provisioning listener copies it across.
  Providers created before this change have a null county and won't appear in
  results until one is set.
- The results and detail screens use `name`, `address`, `contactPhone` and
  `county`. The old Excel data had a per-provider "services" field, which
  `ServiceProvider` doesn't have, so it is no longer shown.

**Architecture:**

```
service_providers (DB)
        │
        ▼
ServiceProviderRepository  ← findByCountyContainingIgnoreCaseOrderByNameAsc
        │
        ▼
ServiceProviderService     ← searchByCounty(q): blank → empty list,
        │                   case-insensitive partial match, sorted by name
        │                 ← searchByCity(q): OrganizationService.citiesMatching(q)
        │                   (organizations.city partial match) → providers by
        │                   organizationId (findByOrganizationIdInOrderByNameAsc),
        │                   each paired with its city (ServiceProviderCityResponse)
        ▼
UssdServiceImpl            ← handlePromptCountyName / handlePromptTownName /
                            handleCountyResults / handleProviderDetail;
                            3 results per USSD screen. Session key `searchMode`
                            (TOWN | COUNTY) picks which search is re-run on
                            paging/back (`townQuery` / `countyQuery`)
        ▲
        │  attraction → county
TouristAttractionService   ← searchByName(q, 3): exact → contains → typo-tolerant
```

`UssdServiceImpl` depends on the `ServiceProviderService` and
`TouristAttractionService` interfaces only, following the cross-feature rule
(never the repositories).

**USSD flow:**

```
Main Menu → 1. Find Hospital
  → 1. County → "Enter county name to search:" → user types query
    → ServiceProviderService.searchByCounty(query)
    → Paginated results (3 per screen), 9 = next page, 0 = back
    → pick a number → detail (name, address, phone, county), 0 = back
  → 2. Town → "Enter town name to search:" → user types query
    → ServiceProviderService.searchByCity(query): providers whose organization's
      `city` contains the query (case-insensitive), sorted by name
    → listed as "Name", or "Name (City)" when the city isn't an exact
      (case-insensitive) match of the query; paging/detail/back as for County
    → no city matches: falls back to searchByCounty(query), first screen headed
      "No town match. County results:"
    → neither matches: "No providers found for '{query}'." → sub-menu
  → 3. Nearest Tourist Attraction → "Enter tourist attraction name:" → user types query
    → TouristAttractionService.searchByName(query, 3)
    → 0 matches: "No tourist attraction found for '{query}'." → sub-menu
    → 1 match: straight to that attraction's county hospital list
    → 2-3 matches: "Select attraction:" numbered list (ATTRACTION_CHOICES), 0 = back;
      picking one goes to its county hospital list
    → hospital list = the county results flow above, with the first screen headed
      "{attraction} - {county}"; paging, detail and back work exactly as for County
    → county has no providers: "No providers found near {attraction} ({county})."
  → 0. Main Menu
```

**Key design decisions:**

- **DB-backed, live:** results reflect the current `service_providers` rows,
  so adding or editing a provider takes effect immediately, with no
  redeploy. The search re-queries on each pagination/back step rather than
  caching results in the Redis session.
- **Search behaviour:** case-insensitive substring match on county. Partial
  matches are intentional — a user typing "Momb" finds Mombasa.
- **Attraction → county → hospitals:** the attraction step only resolves a
  county; it then seeds `countyQuery` in the session and reuses the county
  results flow, so there is one hospital-listing code path. Only the top 3
  attraction matches are offered (one USSD screen, matching the page size) —
  a user with a vaguer query should refine it rather than page.
- **Town search removed:** `ServiceProvider` carries no town/area field, so
  the Town option is a "Coming Soon" placeholder, like Border Point.
- **Excel panel retired, not deleted:** `provider-panel.xlsx`,
  `ProviderPanelLoader`, `ProviderPanelService` and `ProviderPanelEntry` are
  still in the repo (and the loader still runs at startup) but nothing in the
  USSD flow calls them.
- **No results:** returns to the sub-menu with "No providers found for
  '{query}'."

## API Documentation (Swagger)

- Uses `springdoc-openapi-starter-webmvc-ui`: the UI is served at
  `/swagger-ui.html` and the spec at `/v3/api-docs`.
- `config/OpenApiConfig.java` holds the API metadata and the JWT bearer
  security scheme, so the **Authorize** button works in the UI.
- Both endpoints are permitted in `SecurityConfig` for non-production profiles
  only.

## Security

- The JWT signing key is a strong secret of at least 256 bits, supplied via an
  environment variable or secret manager — never committed to the repository
  or `application.yml`.
- Access tokens are short-lived and paired with refresh tokens (handled by the
  `auth` feature).
- **CORS (`CorsConfig`):** browser origins allowed to call the API come from
  `app.cors.allowed-origins` (env `CORS_ALLOWED_ORIGINS`, comma-separated;
  defaults to the production web app plus localhost dev ports). Wired into
  the filter chain with `http.cors(...)` so preflight `OPTIONS` requests are
  answered before authentication. Allowed methods: GET, POST, PUT, PATCH,
  DELETE, OPTIONS.
- Passwords are hashed with BCrypt (`PasswordEncoder` bean in
  `SecurityConfig`).
- **Field-level encryption at rest (`common/crypto`):** sensitive PII and
  medical columns are encrypted with AES-256-GCM via JPA
  `AttributeConverter`s (`EncryptedStringConverter`,
  `EncryptedLocalDateConverter`), applied with `@Convert` on the entity
  fields listed below. Encryption is transparent below the service layer —
  entities expose plaintext getters/setters; only the stored column holds
  ciphertext (base64 of IV || ciphertext || GCM tag, fresh random IV per
  write).
  - `visitor.Visitor`: `fullName`, `passportNumber`, `dateOfBirth`,
    `nationality`, `address`, `email`, `phoneNumber`,
    `underlyingConditions`, `nextOfKinName`, `nextOfKinPhone`.
  - `biometric.BiometricVerification`: `subjectIdNumber`, `embededToken`.
  - `claim.Claim`: `description`, `prescription`, `decisionReason`.
  - `preauthorization.Preauthorization`: `serviceDescription`,
    `decisionReason`.
  - Excluded: `Visitor.facePhotoUrl` (a pointer to externally-stored image,
    not sensitive payload) and `User.email`/`phoneNumber` (auth principal,
    queried on every login — encrypting it would need its own blind index
    and touches the security-critical login path).
  - **Passport-number lookups:** randomized AES-GCM ciphertext can't be
    searched or uniquely constrained by SQL, but `Visitor.passportNumber`
    is looked up (`VisitorRepository.findByPassportNumberHash` /
    `existsByPassportNumberHash*`) and DB-unique among live rows. A second,
    deterministic column — `passportNumberHash`, an HMAC-SHA256 "blind
    index" computed by `BlindIndexService` over the trimmed/uppercased
    passport number — is stored alongside the encrypted value and used for
    all lookup/uniqueness checks instead. `VisitorServiceImpl` computes and
    sets it on every create/update. `Visitor.email` gets the same treatment
    via `emailHash` (`V202608312003__visitor_email_hash.sql`), added for
    Mobile Visitor Login's OTP-by-email lookup — unlike passport number,
    email is not treated as unique, so `emailHash` carries no unique
    constraint.
  - **Keys:** `APP_ENCRYPTION_KEY` (AES data key) and
    `APP_ENCRYPTION_BLIND_INDEX_KEY` (HMAC key) are separate base64-encoded
    256-bit secrets supplied via env vars (`app.encryption.*` in
    `application.yml`), never committed. Key retrieval goes through
    `EncryptionKeyProvider`, an interface `EnvEncryptionKeyProvider`
    implements today — swap in a KMS/Vault-backed implementation later
    without touching entities or converters.
  - **Rotation (not yet implemented):** rotating `APP_ENCRYPTION_KEY`
    requires re-encrypting all existing ciphertext; rotating
    `APP_ENCRYPTION_BLIND_INDEX_KEY` requires rehashing every stored
    `passportNumberHash`. Both are out of scope for v1.
  - **Deploying to an environment with pre-existing plaintext data:**
    `V202608171753__visitor_encryption_columns.sql` adds
    `passport_number_hash` as nullable and un-indexed on purpose — an
    environment with existing visitor rows can't satisfy a `NOT NULL`
    constraint on a brand-new column in one step, and the new code's
    `@Convert` converters would fail decrypting old plaintext on first
    read. Roll out in two stages:
    1. Deploy with `APP_ENCRYPTION_BACKFILL_ENABLED=true` for exactly one
       run. `EncryptionBackfillRunner` (`common/crypto`) reads existing
       plaintext via raw JDBC (bypassing JPA, since the converters assume
       ciphertext), encrypts it, and computes `passport_number_hash` (and,
       since `V202608312003__visitor_email_hash.sql`, `email_hash`) for
       rows still missing it. It's idempotent (columns that already
       decrypt successfully are left alone), so it's safe to re-run if
       interrupted. Set the flag back to `false` afterward.
    2. Once backfill is confirmed complete (no `NULL`
       `passport_number_hash` among live rows, no duplicate hashes), ship
       a follow-up migration adding the `uq_visitors_passport_number_hash`
       unique index (see the dropped `uq_visitors_passport_number` index it
       replaces). That index is `V202610261954__visitor_passport_number_hash_index.sql`,
       a partial unique index `on visitors (passport_number_hash) where deleted = false`
       (live rows only, so soft-deleted visitors can be re-created). It was missing
       until then, which made every create's `existsByPassportNumberHash` and every
       by-passport lookup a sequential scan; it also enforces no duplicate live
       passports under concurrent creates. The `alter column passport_number_hash
       set not null` step is still not applied (the entity declares it `nullable = false`).
    A fresh environment with no pre-existing data can skip the backfill
    step entirely — the hash is always populated at write time by
    `VisitorServiceImpl`.

### Visitor age column

`V202610211446__add_visitor_age.sql` adds nullable `visitors.age` — whole years as
at `date_in` (start of cover), the same value as `Visitor.getAgeAtTravel()`. It is
set by `Visitor.syncAge()` (`@PrePersist`/`@PreUpdate`), so it is filled on create
and recomputed whenever `dateOfBirth` or `dateIn` change. Exposed as `age`
(nullable integer, after `dateOfBirth`) in `VisitorResponse` and `VisitorDetailResponse`. **Backfill:** `date_of_birth` is encrypted, so existing rows are
filled by `VisitorAgeBackfillRunner` (`visitor`), not SQL. Deploy once with
`APP_VISITOR_AGE_BACKFILL_ENABLED=true`, then set it back to `false`. It only
touches rows where `age` is null (idempotent) and includes soft-deleted rows.

## Database Connection Pool (HikariCP)

Spring Boot's default pool is HikariCP. The sizing rule of thumb is
`pool size = (2 × CPU cores) + effective disk spindles`; more connections than
this degrades throughput rather than improving it.

```yaml
spring:
  datasource:
    hikari:
      maximum-pool-size: ${DB_POOL_MAX_SIZE:100}  # was 10; raised after prod pool exhaustion ("Connection is not available")
      minimum-idle: ${DB_POOL_MIN_IDLE:10}
      connection-timeout: 30000   # ms
      max-lifetime: 1800000       # 30 min, below typical DB/firewall timeouts
```

The pool size is overridable per environment via `DB_POOL_MAX_SIZE` / `DB_POOL_MIN_IDLE`.
A bigger pool only buys headroom: the underlying cause of the production exhaustion was
connections held during slow SMTP/PDF work. Ensure PostgreSQL's (and pgpool's)
`max_connections` comfortably exceeds `pool size × application instances`.

## Database Migrations (Flyway)

**Naming convention (from V033 onward):**

```
V<timestamp>__<description>.sql
```

- `timestamp` — `yyyyMMddHHmm`, the moment the migration file was created.
  No sequential number prefix.
- `description` — snake_case summary of the change.

Example: `V202608131430__add_claim_status.sql`

**Problem this solves:** with plain `V<seq>__description.sql` naming, two
developers branching off the same `HEAD` would independently pick the same
next sequence number (e.g. both write `V033__...`). Flyway treats the part
before `__` as the version, so two files with an identical version number are
a hard conflict — whichever branch merges second fails to apply. A pure
12-digit timestamp is unique per file with zero coordination between
developers — nobody needs to know what number a teammate on another branch
just used — and it sorts correctly against every future migration without
ever repeating.

**Config implication:** because merge order no longer guarantees version
order (a migration created earlier can merge and reach an environment after
one created later has already been applied there), Flyway must be allowed to
apply migrations out of strict version order:

```yaml
spring:
  flyway:
    enabled: true
    out-of-order: true   # required by the timestamp-based migration naming convention
```

**Existing migrations (`V001` … `V032`) are not renamed** — this convention
applies only to new migrations going forward. Flyway compares version
numbers numerically (not by string length), so plain two/three-digit
versions like `V032` sort before any 12-digit timestamp automatically; no
renumbering or padding is needed.

`V202610081611__backfill_missing_visitor_benefits.sql` back-fills `visitor_benefits`
for live visitors missing a live row for any live catalog benefit (same limit/status
rules as `VisitorCreatedListener`); it is idempotent and never touches existing rows.

## Code Practices

- **Thin controllers**: no business logic in controllers. They validate input
  (`@Valid`), delegate to the service, and map the result to a response.
- **Small, single-purpose methods**: aim for a maximum of ~20 lines; each
  method does one specific task. Extract private helpers rather than growing a
  method.
- **Unit tests** for every service (Mockito for collaborators) and mapper;
  controller slice tests with `@WebMvcTest` and `spring-security-test`;
  repository tests against H2.
- **Lombok** for boilerplate (`@Getter`, `@Builder`,
  `@RequiredArgsConstructor` for constructor injection). Avoid `@Data` on
  entities.

## Maven Dependencies

Parent: `spring-boot-starter-parent` 3.x. Explicit versions are only needed
where Spring Boot's dependency management does not provide one.

| Dependency | Scope | Purpose |
|---|---|---|
| `spring-boot-starter-web` | compile | REST controllers |
| `spring-boot-starter-data-jpa` | compile | Repositories, entities |
| `spring-boot-starter-validation` | compile | `@Valid` on request DTOs |
| `spring-boot-starter-security` | compile | Auth filter chain, role-based access |
| `spring-boot-starter-amqp` | compile | RabbitMQ messaging |
| `spring-boot-starter-mail` | compile | SMTP sending (`common/email/EmailService`) |
| `spring-boot-starter-cache` | compile | `@Cacheable` for `CurrencyConversionService` (`config/CacheConfig`) |
| `com.github.ben-manes:caffeine` | compile | In-memory cache backend (`fxRates`, 24h TTL) |
| `spring-boot-starter-thymeleaf` | compile | Policy document HTML templating |
| `io.github.openhtmltopdf:openhtmltopdf-pdfbox` | compile | HTML → PDF rendering for the emailed policy certificate |
| `org.apache.pdfbox:pdfbox` (3.0.x, pinned) | compile | `PDFMergerUtility` merges uploaded document PDFs (`document/PdfMergeService`) |
| `com.azure:azure-storage-blob` (12.14.x, not managed by Spring Boot) | compile | Azure Blob backend for `DocumentStorage` |
| `org.springdoc:springdoc-openapi-starter-webmvc-ui` (2.6.x) | compile | Swagger UI + OpenAPI docs |
| `org.postgresql:postgresql` | runtime | Production database driver |
| `io.jsonwebtoken:jjwt-api` (0.12.x) | compile | JWT for `JwtTokenProvider` |
| `io.jsonwebtoken:jjwt-impl` (0.12.x) | runtime | JWT implementation |
| `io.jsonwebtoken:jjwt-jackson` (0.12.x) | runtime | JWT JSON serialization |
| `org.flywaydb:flyway-core` + `flyway-database-postgresql` | compile | Schema migrations |
| `org.projectlombok:lombok` | provided (optional) | Boilerplate reduction |
| `spring-boot-starter-test` | test | JUnit 5, Mockito, AssertJ |
| `spring-security-test` | test | `@WithMockUser`, security test support |
| `com.h2database:h2` | test | In-memory database for tests |

```xml
<dependencies>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-data-jpa</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-validation</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-security</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-amqp</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-mail</artifactId>
    </dependency>
    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-thymeleaf</artifactId>
    </dependency>
    <dependency>
        <groupId>io.github.openhtmltopdf</groupId>
        <artifactId>openhtmltopdf-pdfbox</artifactId>
        <version>1.1.70</version>
    </dependency>
    <dependency>
        <groupId>org.springdoc</groupId>
        <artifactId>springdoc-openapi-starter-webmvc-ui</artifactId>
        <version>2.6.0</version>
    </dependency>

    <dependency>
        <groupId>org.postgresql</groupId>
        <artifactId>postgresql</artifactId>
        <scope>runtime</scope>
    </dependency>
    <dependency>
        <groupId>org.flywaydb</groupId>
        <artifactId>flyway-core</artifactId>
    </dependency>
    <dependency>
        <groupId>org.flywaydb</groupId>
        <artifactId>flyway-database-postgresql</artifactId>
    </dependency>

    <dependency>
        <groupId>io.jsonwebtoken</groupId>
        <artifactId>jjwt-api</artifactId>
        <version>0.12.6</version>
    </dependency>
    <dependency>
        <groupId>io.jsonwebtoken</groupId>
        <artifactId>jjwt-impl</artifactId>
        <version>0.12.6</version>
        <scope>runtime</scope>
    </dependency>
    <dependency>
        <groupId>io.jsonwebtoken</groupId>
        <artifactId>jjwt-jackson</artifactId>
        <version>0.12.6</version>
        <scope>runtime</scope>
    </dependency>

    <dependency>
        <groupId>org.projectlombok</groupId>
        <artifactId>lombok</artifactId>
        <optional>true</optional>
    </dependency>

    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-test</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>org.springframework.security</groupId>
        <artifactId>spring-security-test</artifactId>
        <scope>test</scope>
    </dependency>
    <dependency>
        <groupId>com.h2database</groupId>
        <artifactId>h2</artifactId>
        <scope>test</scope>
    </dependency>
</dependencies>
```
## Request actor and DIRECT/PROXY submission channel

The Minet provider portal calls this API as one shared service account and, on every `POST`/`PUT`/`PATCH`, adds an
`actor` object `{ username, providerUserId, inboundUserId }` (any field may be `""`) — a top-level JSON property, or a
multipart part named `actor` (JSON, with or without a filename) on the document uploads.

- **Capture** (`common/actor`): `ActorCaptureFilter` reads the top-level `actor` of JSON write bodies into a request
  attribute and replays the body untouched; `ActorAuditInterceptor.preHandle` does the same for the multipart part.
  An `actor` that is a JSON object counts as present even if its fields are empty; `null`/missing/non-object does not.
  Unknown JSON properties are already ignored by Spring Boot's default Jackson config, so DTOs are unchanged.
  `ActorContext.current()` exposes it to services.
- **Audit:** every write that returns `< 400` and carried an actor adds a row to `actor_audit` (method, URI, matched
  pattern, status, the three actor fields, the token's principal, time). Recording never fails the request. The actor is
  client-supplied: it is for attribution and classification only, never authorisation (the token still decides).
- **Channel:** `POST /preauthorizations`, `POST /claims` and `POST /claims/from-preauthorization/{id}` store
  `MinetCaptureType.DC` when an actor was present, else `PROXY`, in the existing `minetPreauthType` / `minetClaimType`
  columns, set once at creation. Records from Minet imports keep the type Minet sent; records from before this
  change have no value and read as PROXY.
- **API:** `PreauthorizationResponse` and `ClaimResponse` have `submissionChannel` (`DIRECT` for `DC`, else `PROXY`).
  The claim and pre-authorization list, summary and export filters take `submissionChannel=DIRECT|PROXY`
  (`SubmissionChannel`; PROXY also matches records with no value).

### Minet records are read-only

Claims and pre-authorizations with `source = MINET` (imported through the Minet webhooks) cannot be changed by a
signed-in user other than `ADMIN`: `MinetRecordGuard.assertEditable` throws `IllegalStateException` → `409`
("This claim/pre-authorization was created in Minet and is read-only here"). Guarded: claim update, decision,
mark-paid, delete, attach invoice and invoice create/update/delete (via `InvoiceChangedEvent`); pre-authorization
update, enhancement, discharge request, decision, delete and provider reassignment. Documents are not blocked.
The Minet webhooks/imports (which run as ADMIN), events and jobs without a signed-in user are unaffected; converting a
Minet pre-authorization to a claim was already refused.

`PreauthorizationResponse` and `ClaimResponse` also carry `source` (`INBOUND` or `MINET`) so clients can tell which
records are read-only for non-admins (see above) and hide the edit actions.
