/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package service

import helpers.ConnectorSpecHelper
import models.auditing.{ObligedEntityAuditEvent, ObligedEntityAuditFileDetailsEvent, ObligedEntityAuditResponseEvent}
import models.requests.IdentifierRequest
import models.{FileDetails, Identifier, URN, UTR}
import play.api.http.HeaderNames
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.{JsNumber, JsString, JsValue, Json}
import play.api.mvc.{AnyContent, Headers}
import play.api.test.{FakeHeaders, FakeRequest}
import services.{AuditService, LocalDateTimeService}
import uk.gov.hmrc.auth.core.AffinityGroup
import uk.gov.hmrc.auth.core.AffinityGroup.*
import uk.gov.hmrc.play.audit.http.connector.AuditConnector

import java.time.LocalDateTime

class AuditServiceSpec extends ConnectorSpecHelper {

  given ec: scala.concurrent.ExecutionContext = scala.concurrent.ExecutionContext.global

  override def applicationBuilder(): GuiceApplicationBuilder =
    super.applicationBuilder().configure(auditingEnabled*)

  override def beforeEach(): Unit = {
    super.beforeEach()
    stubAudit()
  }

  private def auditService(fixedNow: String): AuditService =
    new AuditService(
      injector.instanceOf[AuditConnector],
      new LocalDateTimeService {
        override def now: LocalDateTime = LocalDateTime.parse(fixedNow)
      }
    )

  private val event: String      = "event"
  private val internalId: String = "internalId"
  private val sessionId: String  = "sessionId"

  "Audit service" must {

    "build audit payload from request when no payload provided" when {

      "date header; agent affinity; utr identifier" in {

        val date: String     = "Wed, 16 Oct 2019 07:28:00 GMT"
        val headers: Headers = Headers((HeaderNames.DATE, date))

        val affinity: AffinityGroup = Agent
        val utr: String             = "utr"
        val identifier: Identifier  = UTR(utr)

        val request: IdentifierRequest[AnyContent] =
          IdentifierRequest(FakeRequest().withHeaders(headers), internalId, identifier, sessionId, affinity)

        auditService("2000-01-01T00:00:00").audit(event)(using request, hc)

        val expectedPayload = ObligedEntityAuditEvent(
          internalAuthId = internalId,
          identifier = utr,
          affinity = affinity,
          dateTime = date
        )

        verifyAudit(event, Json.toJson(expectedPayload))
      }

      "no date header; org affinity; urn identifier" in {

        val date: String = "2021-01-01T09:30:15"

        val affinity: AffinityGroup = Organisation
        val urn: String             = "urn"
        val identifier: Identifier  = URN(urn)

        val request: IdentifierRequest[AnyContent] =
          IdentifierRequest(FakeRequest(), internalId, identifier, sessionId, affinity)

        auditService(date).audit(event)(using request, hc)

        val expectedPayload = ObligedEntityAuditEvent(
          internalAuthId = internalId,
          identifier = urn,
          affinity = affinity,
          dateTime = date
        )

        verifyAudit(event, Json.toJson(expectedPayload))
      }
    }

    "build audit payload from request when payload provided" when {

      "no date header; agent affinity; utr identifier" in {

        val date: String = "2021-01-01T09:30:15"

        val affinity: AffinityGroup = Agent
        val utr: String             = "utr"
        val identifier: Identifier  = UTR(utr)

        val response: JsValue                      = JsNumber(10.443335)
        val request: IdentifierRequest[AnyContent] =
          IdentifierRequest(FakeRequest(), internalId, identifier, sessionId, affinity)

        auditService(date).audit(event, response)(using request, hc)

        val expectedPayload = ObligedEntityAuditResponseEvent(
          internalAuthId = internalId,
          identifier = utr,
          affinity = affinity,
          dateTime = date,
          response = response
        )

        verifyAudit(event, Json.toJson(expectedPayload))
      }

      "with date header; agent affinity; utr identifier" in {

        val date: String = "2021-01-01T09:30:15"

        val affinity: AffinityGroup = Agent
        val utr: String             = "utr"
        val identifier: Identifier  = UTR(utr)

        val headers     = FakeHeaders(Seq((HeaderNames.DATE, date)))
        val fakeRequest = FakeRequest().withHeaders(headers)

        val response: JsValue                      = JsNumber(10.443335)
        val request: IdentifierRequest[AnyContent] =
          IdentifierRequest(fakeRequest, internalId, identifier, sessionId, affinity)

        auditService("2000-01-01T00:00:00").audit(event, response)(using request, hc)

        val expectedPayload = ObligedEntityAuditResponseEvent(
          internalAuthId = internalId,
          identifier = utr,
          affinity = affinity,
          dateTime = date,
          response = response
        )

        verifyAudit(event, Json.toJson(expectedPayload))
      }

      "with date header; agent affinity; utr identifier; string payload" in {

        val date: String = "2021-01-01T09:30:15"

        val affinity: AffinityGroup = Agent
        val utr: String             = "utr"
        val identifier: Identifier  = UTR(utr)

        val headers     = FakeHeaders(Seq((HeaderNames.DATE, date)))
        val fakeRequest = FakeRequest().withHeaders(headers)

        val response: JsValue                      = JsString("test")
        val request: IdentifierRequest[AnyContent] =
          IdentifierRequest(fakeRequest, internalId, identifier, sessionId, affinity)

        auditService("2000-01-01T00:00:00").audit(event, response)(using request, hc)

        val expectedPayload = ObligedEntityAuditResponseEvent(
          internalAuthId = internalId,
          identifier = utr,
          affinity = affinity,
          dateTime = date,
          response = response
        )

        verifyAudit(event, Json.toJson(expectedPayload))
      }
    }

    "build audit by load from request and file" when {

      "with date header" in {

        val date: String  = "2021-01-01T09:30:15"
        val date2: String = "2022-01-01T09:30:15"

        val affinity: AffinityGroup = Agent
        val utr: String             = "utr"
        val identifier: Identifier  = UTR(utr)

        val headers     = FakeHeaders(Seq((HeaderNames.DATE, date)))
        val fakeRequest = FakeRequest().withHeaders(headers)

        val fileDetails = FileDetails("abc", "def", 10L)

        val request: IdentifierRequest[AnyContent] =
          IdentifierRequest(fakeRequest, internalId, identifier, sessionId, affinity)

        auditService(date2).auditFileDetails(event, fileDetails)(using request, hc)

        val expectedPayload = ObligedEntityAuditFileDetailsEvent(
          internalAuthId = internalId,
          identifier = utr,
          affinity = affinity,
          dateTime = date,
          fileName = fileDetails.fileName,
          fileType = fileDetails.fileType,
          fileSize = fileDetails.fileSize,
          fileGenerationDateTime = date2
        )

        verifyAudit(event, Json.toJson(expectedPayload))
      }

      "without date in header" in {

        val date: String = "2021-01-01T09:30:15"

        val affinity: AffinityGroup = Agent
        val utr: String             = "utr"
        val identifier: Identifier  = UTR(utr)

        val fileDetails = FileDetails("abc", "def", 10L)

        val request: IdentifierRequest[AnyContent] =
          IdentifierRequest(FakeRequest(), internalId, identifier, sessionId, affinity)

        auditService(date).auditFileDetails(event, fileDetails)(using request, hc)

        val expectedPayload = ObligedEntityAuditFileDetailsEvent(
          internalAuthId = internalId,
          identifier = utr,
          affinity = affinity,
          dateTime = date,
          fileName = fileDetails.fileName,
          fileType = fileDetails.fileType,
          fileSize = fileDetails.fileSize,
          fileGenerationDateTime = date
        )

        verifyAudit(event, Json.toJson(expectedPayload))
      }
    }
  }

}
