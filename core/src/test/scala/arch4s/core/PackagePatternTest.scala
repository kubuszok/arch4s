package arch4s.core

class PackagePatternTest extends munit.FunSuite:
  test("exact package matches itself and subpackages") {
    assert(PackagePattern.matches(Package("com.myapp.web"), "com.myapp.web"))
    assert(PackagePattern.matches(Package("com.myapp.web"), "com.myapp.web.rest"))
    assert(!PackagePattern.matches(Package("com.myapp.web"), "com.myapp.webapp"))
    assert(!PackagePattern.matches(Package("com.myapp.web"), "com.myapp.service"))
  }

  test("'..' matches any number of segments including zero") {
    assert(PackagePattern.matches(Package("com.myapp..web"), "com.myapp.web"))
    assert(PackagePattern.matches(Package("com.myapp..web"), "com.myapp.web.rest"))
    assert(PackagePattern.matches(Package("com.myapp..web"), "com.myapp.a.b.web"))
    assert(!PackagePattern.matches(Package("com.myapp..web"), "com.myapp.webapp"))
  }

  test("'..' alone matches everything") {
    assert(PackagePattern.matches(Package(".."), "com.myapp.web"))
    assert(PackagePattern.matches(Package(".."), ""))
  }

  test("leading '..' matches in any package") {
    assert(PackagePattern.matches(Package("..service"), "com.myapp.service"))
    assert(PackagePattern.matches(Package("..service"), "com.myapp.service.impl"))
    assert(!PackagePattern.matches(Package("..service"), "com.myapp.web"))
  }

  test("matchesExactly matches only the whole package, not its sub-packages") {
    assert(PackagePattern.matchesExactly(Package("app.orders"), "app.orders"))
    assert(!PackagePattern.matchesExactly(Package("app.orders"), "app.orders.domain"))
    assert(!PackagePattern.matchesExactly(Package("app.orders"), "app"))
    assert(PackagePattern.matchesExactly(Package("app.orders.."), "app.orders.domain"))
    assert(PackagePattern.matchesExactly(Package("app.orders.."), "app.orders"))
  }
end PackagePatternTest
