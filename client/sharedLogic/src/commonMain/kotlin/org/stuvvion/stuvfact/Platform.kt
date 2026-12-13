package org.stuvvion.stuvfact

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform