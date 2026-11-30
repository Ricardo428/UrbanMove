package es.ulpgc.urbanmove.lambdas.marts;

import java.net.URI;
import java.util.List;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.services.s3.S3Client;

/** El Data Lake sobre S3, solo lectura. */
final class S3LakeReader implements LakeReader {

    private final S3Client s3;
    private final String bucket;

    S3LakeReader(S3Client s3, String bucket) {
        this.s3 = s3;
        this.bucket = bucket;
    }

    /** Igual que en la Lambda de refinado: DATALAKE_ENDPOINT solo se define en local (LocalStack). */
    static S3LakeReader fromEnvironment() {
        String bucket = System.getenv("DATALAKE_BUCKET");
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("Falta la variable de entorno DATALAKE_BUCKET");
        }
        var builder = S3Client.builder().httpClientBuilder(UrlConnectionHttpClient.builder());
        String endpoint = System.getenv("DATALAKE_ENDPOINT");
        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint)).forcePathStyle(true);
        }
        return new S3LakeReader(builder.build(), bucket);
    }

    @Override
    public List<String> list(String prefix) {
        return s3.listObjectsV2Paginator(request -> request.bucket(bucket).prefix(prefix)).contents().stream()
                .map(object -> object.key()).sorted().toList();
    }

    @Override
    public String read(String key) {
        return s3.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asUtf8String();
    }
}
