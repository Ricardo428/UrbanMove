package es.ulpgc.urbanmove.lambdas.refinement;

import java.net.URI;
import java.util.List;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

/** El Data Lake sobre S3. */
final class S3LakeStore implements LakeStore {

    private final S3Client s3;
    private final String bucket;

    S3LakeStore(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    /**
     * Lee el bucket de DATALAKE_BUCKET. DATALAKE_ENDPOINT solo se define en local (LocalStack): en AWS se deja
     * vacío y el SDK usa el S3 de verdad. Región y credenciales las pone Lambda (AWS_REGION, rol de ejecución).
     */
    static S3LakeStore fromEnvironment() {
        String bucket = System.getenv("DATALAKE_BUCKET");
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("Falta la variable de entorno DATALAKE_BUCKET");
        }
        var builder = S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder());
        String endpoint = System.getenv("DATALAKE_ENDPOINT");
        if (endpoint != null && !endpoint.isBlank()) {
            // LocalStack no resuelve nombres como bucket.localstack: se pide por ruta (localstack:4566/bucket/clave).
            builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
        }
        return new S3LakeStore(builder.build(), bucket);
    }

    @Override
    public List<String> list(String prefix) {
        // El paginador sigue pidiendo páginas mientras haya más de 1000 claves.
        return s3.listObjectsV2Paginator(request -> request.bucket(bucket).prefix(prefix)).contents().stream()
                .map(object -> object.key()).sorted().toList();
    }

    @Override
    public String read(String key) {
        return s3.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asUtf8String();
    }

    @Override
    public void write(String key, String content) {
        s3.putObject(request -> request.bucket(bucket).key(key).contentType("application/x-ndjson"),
                RequestBody.fromString(content));
    }

    @Override
    public void delete(String key) {
        s3.deleteObject(request -> request.bucket(bucket).key(key));
    }
}
