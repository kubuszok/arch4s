package arch4s.library

import arch4s.core.*
import arch4s.lang.Arch4sAssertionError

class PublicApiTest extends munit.FunSuite:
  private val PublicApiAnn = AnnotationRef(TypeRef("arch4s.core.publicApi"))
  private val InternalAnn = AnnotationRef(TypeRef("arch4s.core.internal"))

  private def cls(pkg: String, name: String, annotations: List[AnnotationRef], deps: String*): ScalaType =
    val ref = TypeRef(s"$pkg.$name")
    ScalaType(
      ref,
      pkg,
      Set.empty,
      annotations,
      Nil,
      Nil,
      deps.map(t => Dependency(ref, None, TypeRef(t), DepKind.Call)).toList
    )

  test("noPublicApiDependsOnInternal: @publicApi class depending on @internal class fails") {
    val api = cls("com.app.api", "ApiService", List(PublicApiAnn), "com.app.internal.Secret")
    val secret = cls("com.app.internal", "Secret", List(InternalAnn))
    val model = ScalaTypes(List(api, secret))
    val err = intercept[Arch4sAssertionError](PublicApi.noPublicApiDependsOnInternal.check(model))
    assert(err.getMessage.contains("com.app.api.ApiService"), err.getMessage)
    assert(err.getMessage.contains("com.app.internal.Secret"), err.getMessage)
    // internal depending on internal is fine
    val secret2 = cls("com.app.internal", "Secret2", List(InternalAnn), "com.app.internal.Secret")
    PublicApi.noPublicApiDependsOnInternal.check(ScalaTypes(List(secret, secret2)))
    // publicApi member (not class) depending on internal also fails
    val withMember = secret.copy(members =
      List(Member("run", MemberKind.Method, secret.ref, "run(): Unit", annotations = List(PublicApiAnn)))
    )
    val withDep = withMember.copy(dependencies =
      List(Dependency(secret.ref, Some("run"), TypeRef("com.app.internal.Secret2"), DepKind.Call))
    )
    val m2 = ScalaTypes(List(withDep, cls("com.app.internal", "Secret2", List(InternalAnn))))
    val err2 = intercept[Arch4sAssertionError](PublicApi.noPublicApiDependsOnInternal.check(m2))
    assert(err2.getMessage.contains("Secret.run"), err2.getMessage)
  }

  test("internalOnlyAccessedBy: @internal class accessed from a non-allowed package fails") {
    val secret = cls("com.app.internal", "Secret", List(InternalAnn))
    val outside = cls("com.app.web", "WebController", Nil, "com.app.internal.Secret")
    val allowed = cls("com.app.allowed", "Helper", Nil, "com.app.internal.Secret")
    val err = intercept[Arch4sAssertionError](
      PublicApi.internalOnlyAccessedBy(Package("com.app..allowed")).check(ScalaTypes(List(secret, outside, allowed)))
    )
    assert(err.getMessage.contains("com.app.web.WebController"), err.getMessage)
    assert(!err.getMessage.contains("com.app.allowed.Helper"), err.getMessage)
    // everything allowed -> passes
    PublicApi.internalOnlyAccessedBy(Package("com.app..")).check(ScalaTypes(List(secret, outside, allowed)))
  }
end PublicApiTest
