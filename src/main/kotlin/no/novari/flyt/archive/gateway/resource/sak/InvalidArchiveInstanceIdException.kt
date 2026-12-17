package no.novari.flyt.archive.gateway.resource.sak

class InvalidArchiveInstanceIdException(
    archiveInstanceId: String,
) : RuntimeException("Invalid archiveInstanceId=$archiveInstanceId")
