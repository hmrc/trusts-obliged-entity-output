import play.sbt.PlayImport.ws
import sbt.*

object AppDependencies {

  private val mongoHmrcVersion = "2.15.0"
  private val bootstrapVersion = "10.10.0"

  private val compile: Seq[ModuleID] = Seq(
    "uk.gov.hmrc"       %% "bootstrap-backend-play-30" % bootstrapVersion,
    "uk.gov.hmrc.mongo" %% "hmrc-mongo-play-30"        % mongoHmrcVersion,
    "com.networknt"      % "json-schema-validator"     % "3.0.9",
    ws
  )

  private val test: Seq[ModuleID] = Seq(
    "uk.gov.hmrc.mongo" %% "hmrc-mongo-test-play-30" % mongoHmrcVersion,
    "uk.gov.hmrc"       %% "bootstrap-test-play-30"  % bootstrapVersion
  ).map(_ % Test)

  def apply(): Seq[ModuleID] = compile ++ test

}
