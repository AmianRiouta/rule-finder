package io.github.amianriouta.rulefinder.config.api

/** A requested page: `page` counts from 0. */
data class Paging(
    val page: Int,
    val size: Int,
) {
    val offset: Long get() = page.toLong() * size

    companion object {
        const val DEFAULT_SIZE = 50
        const val MAX_SIZE = 200

        fun of(
            page: Int,
            size: Int,
        ): Paging {
            if (page < 0) throw InvalidRequestException("page must be 0 or more")
            if (size !in 1..MAX_SIZE) throw InvalidRequestException("size must be between 1 and $MAX_SIZE")
            return Paging(page, size)
        }
    }
}

/** One page of a list, with the size of the whole list. */
data class Page<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalItems: Long,
    val totalPages: Long,
) {
    companion object {
        fun <T> of(
            items: List<T>,
            paging: Paging,
            totalItems: Long,
        ) = Page(items, paging.page, paging.size, totalItems, (totalItems + paging.size - 1) / paging.size)
    }
}
