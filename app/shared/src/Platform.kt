package au.galaxynexus.createmon

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform
