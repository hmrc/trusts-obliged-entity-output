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

package controllers

import com.github.tomakehurst.wiremock.client.WireMock.*
import config.Constants.PDF
import helpers.ConnectorSpecHelper
import helpers.JsonHelper.getJsonValueFromFile
import models.*
import models.auditing.Events.*
import models.auditing.{ObligedEntityAuditEvent, ObligedEntityAuditFileDetailsEvent, ObligedEntityAuditResponseEvent}
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.util.ByteString
import org.mongodb.scala.SingleObservableFuture
import org.mongodb.scala.bson.BsonDocument
import org.scalatest.BeforeAndAfterEach
import play.api.Play.materializer
import play.api.inject.bind
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.libs.json.{JsString, JsValue, Json}
import play.api.mvc.Result
import play.api.test.FakeRequest
import play.api.test.Helpers.*
import repositories.NrsLockRepository
import services.LocalDateTimeService
import uk.gov.hmrc.auth.core.AffinityGroup.Organisation
import uk.gov.hmrc.mongo.test.MongoSupport
import utils.NRSJsonBridge.transformForNRS
import utils.NrsRequestMapper

import java.time.LocalDateTime
import scala.concurrent.Await
import scala.concurrent.duration.Duration

class PdfControllerSpec extends ConnectorSpecHelper, MongoSupport, BeforeAndAfterEach {

  private val identifier: String = "1234567890"
  private val internalId: String = "internalId"

  private val ifsUrl  = s"/trusts/obliged-entities/UTR/$identifier"
  private val hipUrl  = s"/etmp/RESTAdapter/trustsandestates/obliged-entities/UTR/$identifier"
  private val pingUrl = "/generate-pdf/ping"
  private val pdfUrl  = "/generate-pdf/template/trusts-5mld-1-2-0/signed-pdf"

  private val now: LocalDateTime = LocalDateTime.of(2021, 2, 3, 9, 30)
  private val fileName: String   = "1234567890-2021-02-03--09-30-00.pdf"

  private val trustJson: JsValue    = getJsonValueFromFile("valid-ifs.json")
  private val hipJson: JsValue      = getJsonValueFromFile("valid-hip.json")
  private val hipForNrs: JsValue    = hipJson.transformForNRS
  private val responseBody: String  = "abcdef"
  private val contentLength: Long   = responseBody.length.toLong
  private val nrsBadRequest: String = """[{"message":"Invalid request body"}]"""

  override def applicationBuilder(): GuiceApplicationBuilder =
    super
      .applicationBuilder()
      .configure(
        auditingEnabled ++ Seq(
          "mongodb.uri"                                     -> mongoUri,
          "microservice.services.hip.obliged-entities.port" -> server.port()
        )*
      )
      .overrides(bind[LocalDateTimeService].toInstance(new LocalDateTimeService {
        override def now: LocalDateTime = PdfControllerSpec.this.now
      }))

  private lazy val controller: PdfController = injector.instanceOf[PdfController]

  private lazy val hipController: PdfController =
    applicationBuilder().configure("features.hip.obligedEntities" -> true).build().injector.instanceOf[PdfController]

  private lazy val repository: NrsLockRepository = injector.instanceOf[NrsLockRepository]

  override def beforeEach(): Unit = {
    super.beforeEach()
    await(repository.collection.deleteMany(BsonDocument()).toFuture())
    stubAudit()
  }

  private def stubPing(status: Int): Unit =
    server.stubFor(get(urlEqualTo(pingUrl)).willReturn(aResponse().withStatus(status)))

  private def stubNrs(payload: JsValue, status: Int, body: String = ""): Unit =
    server.stubFor(
      post(urlEqualTo(pdfUrl))
        .withRequestBody(equalToJson(Json.stringify(payload)))
        .willReturn(aResponse().withStatus(status).withBody(body))
    )

  private def stubNrsPdf(payload: JsValue): Unit =
    server.stubFor(
      post(urlEqualTo(pdfUrl))
        .withRequestBody(equalToJson(Json.stringify(payload)))
        .willReturn(ok(responseBody).withHeader(CONTENT_LENGTH, contentLength.toString))
    )

  private def lockStatus: Boolean = await(repository.getLock(internalId, identifier))

  private def responseEvent(payload: JsValue): JsValue =
    Json.toJson(ObligedEntityAuditResponseEvent(internalId, identifier, Organisation, now.toString, payload))

  private val fileDetailsEvent: JsValue =
    Json.toJson(
      ObligedEntityAuditFileDetailsEvent(
        internalId,
        identifier,
        Organisation,
        now.toString,
        fileName,
        PDF,
        contentLength,
        now.toString
      )
    )

  private def getSourceString(result: Result): String = {
    val sink = Sink.fold[String, ByteString]("") { case (acc, str) =>
      acc + str.utf8String
    }
    Await.result(result.body.dataStream.runWith(sink), Duration.Inf)
  }

  "PdfController" when {
    ".getPdf" when {
      "there is no lock in mongo" must {
        "return a successful response" when {

          "a pdf is generated using Ifs" in {

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(trustJson))
            stubNrsPdf(trustJson)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe OK

              result.header.headers mustEqual Map(
                CONTENT_DISPOSITION -> s"${appConfig.inlineOrAttachment}; filename=$fileName"
              )

              result.body.contentLength.get mustBe contentLength
              result.body.contentType.get   mustBe PDF

              getSourceString(result) mustEqual responseBody

              verifyAudit(IF_DATA_RECEIVED, responseEvent(trustJson))
              verifyAudit(NRS_DATA_RECEIVED, fileDetailsEvent)
              lockStatus mustBe false
            }
          }

          "a pdf is generated using HIP" in {

            stubPing(OK)
            stubForGet(hipUrl, OK, Json.stringify(hipJson))
            stubNrsPdf(NrsRequestMapper.toNrsRequest(hipForNrs))

            whenReady(hipController.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe OK

              getSourceString(result) mustEqual responseBody

              verifyAudit(HIP_DATA_RECEIVED, responseEvent(hipForNrs))
              verifyAudit(NRS_DATA_RECEIVED, fileDetailsEvent)
              server.verify(1, postRequestedFor(urlEqualTo(pdfUrl)))
              server.verify(0, getRequestedFor(urlEqualTo(ifsUrl)))
              lockStatus mustBe false
            }
          }
        }

        "return a ServiceUnavailable error" when {

          "IF is unavailable" in {

            stubPing(OK)
            stubForGet(ifsUrl, SERVICE_UNAVAILABLE)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe SERVICE_UNAVAILABLE

              verifyAudit(IF_ERROR, responseEvent(JsString("ServiceUnavailableTrustDataResponse")))
              server.verify(0, postRequestedFor(urlEqualTo(pdfUrl)))
            }
          }

          "NRS pings successfully but is unavailable when the getPdf call is made" in {

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(trustJson))
            stubNrs(trustJson, SERVICE_UNAVAILABLE)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe SERVICE_UNAVAILABLE

              verifyAudit(IF_DATA_RECEIVED, responseEvent(trustJson))
              verifyAudit(NRS_ERROR, responseEvent(JsString("ServiceUnavailableResponse")))
            }
          }

          "NRS ping fails" in {

            stubPing(SERVICE_UNAVAILABLE)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe SERVICE_UNAVAILABLE

              verifyAudit(NRS_ERROR, responseEvent(JsString("ServiceUnavailableResponse")))
              server.verify(0, getRequestedFor(urlEqualTo(ifsUrl)))
              lockStatus mustBe false
            }
          }
        }

        "return an InternalServerError" when {

          "HIP is unavailable" in {

            stubPing(OK)
            stubForGet(hipUrl, SERVICE_UNAVAILABLE)

            whenReady(hipController.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(HIP_ERROR, responseEvent(JsString("InternalServerErrorTrustDataResponse")))
            }
          }

          "error retrieving trust data from IF" in {

            stubPing(OK)
            stubForGet(ifsUrl, INTERNAL_SERVER_ERROR)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(IF_ERROR, responseEvent(JsString("InternalServerErrorTrustDataResponse")))
            }
          }

          "error retrieving trust data from HIP" in {

            stubPing(OK)
            stubForGet(hipUrl, INTERNAL_SERVER_ERROR)

            whenReady(hipController.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(HIP_ERROR, responseEvent(JsString("InternalServerErrorTrustDataResponse")))
            }
          }

          "error retrieving PDF from NRS" in {

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(trustJson))
            stubNrs(trustJson, INTERNAL_SERVER_ERROR)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(IF_DATA_RECEIVED, responseEvent(trustJson))
              verifyAudit(NRS_ERROR, responseEvent(JsString("InternalServerErrorResponse")))
              lockStatus mustBe true
            }
          }

          "bad request returned from NRS" in {

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(trustJson))
            stubNrs(trustJson, BAD_REQUEST, "[]")

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(IF_DATA_RECEIVED, responseEvent(trustJson))
              verifyAudit(NRS_ERROR, responseEvent(JsString("BadRequestResponse()")))
            }
          }

          "bad request returned from NRS with logging enabled" in {

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(trustJson))
            stubNrs(trustJson, BAD_REQUEST, nrsBadRequest)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(IF_DATA_RECEIVED, responseEvent(trustJson))
              verifyAudit(NRS_ERROR, responseEvent(JsString("""BadRequestResponse("Invalid request body")""")))
            }
          }

          "return an InternalServerError for an unknown NRS response type" in {

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(trustJson))
            stubNrs(trustJson, UNAUTHORIZED)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(IF_DATA_RECEIVED, responseEvent(trustJson))
              verifyAudit(NRS_ERROR, responseEvent(JsString("UnauthorisedResponse")))
            }
          }

          "return an InternalServerError for NotFoundResponse from NRS" in {

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(trustJson))
            stubNrs(trustJson, NOT_FOUND)

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(IF_DATA_RECEIVED, responseEvent(trustJson))
              verifyAudit(NRS_ERROR, responseEvent(JsString("NotFoundResponse")))
            }
          }

          "validation fails for the IF payload" in {

            val invalidJson = getJsonValueFromFile("invalid-ifs.json")

            stubPing(OK)
            stubForGet(ifsUrl, OK, Json.stringify(invalidJson))

            whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              // IF payload is audited before validation
              verifyAudit(IF_DATA_RECEIVED, responseEvent(invalidJson))
              server.verify(0, postRequestedFor(urlEqualTo(pdfUrl)))
            }
          }

          "validation fails for the HIP payload" in {

            val invalidJson = getJsonValueFromFile("invalid-hip.json")

            stubPing(OK)
            stubForGet(hipUrl, OK, Json.stringify(invalidJson))

            whenReady(hipController.getPdf(identifier)(FakeRequest())) { result =>
              result.header.status mustBe INTERNAL_SERVER_ERROR

              verifyAudit(HIP_DATA_RECEIVED, responseEvent(invalidJson.transformForNRS))
              server.verify(0, postRequestedFor(urlEqualTo(pdfUrl)))
            }
          }
        }
      }

      "there is a lock in mongo" must {
        "return a 429 (TOO_MANY_REQUESTS) response" in {

          stubPing(OK)
          await(repository.setLock(NrsLock.build(internalId, identifier, locked = true)))

          whenReady(controller.getPdf(identifier)(FakeRequest())) { result =>
            result.header.status mustBe TOO_MANY_REQUESTS

            verifyAudit(
              EXCESSIVE_REQUESTS,
              Json.toJson(ObligedEntityAuditEvent(internalId, identifier, Organisation, now.toString))
            )
            server.verify(0, getRequestedFor(urlEqualTo(ifsUrl)))
          }
        }
      }
    }
  }

}
