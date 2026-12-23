package com.flowcortex.asset.application;

import com.flowcortex.asset.infrastructure.CoverImageQueries;
import com.flowcortex.asset.infrastructure.CoverImageQueries.CoverImage;
import com.flowcortex.workflow.api.CoverImages;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
class CoverImagesImpl implements CoverImages {

    /** The link's file name: the asset's own title is the owner's and other members read this link. */
    private static final String FILE_TITLE = "cover";

    private final CoverImageQueries images;
    private final AssetViews views;

    CoverImagesImpl(CoverImageQueries images, AssetViews views) {
        this.images = images;
        this.views = views;
    }

    @Override
    public Map<Cover, String> links(Collection<Cover> covers) {
        Map<Cover, String> links = new HashMap<>();
        for (CoverImage image : images.live(covers.stream().map(Cover::assetId).distinct().toList())) {
            Cover cover = new Cover(image.ownerId(), image.id());
            if (covers.contains(cover)) {
                String url = views.signedThumbnail(image.id(), FILE_TITLE, image.mimeType(), image.bucket(),
                        image.objectKey());
                if (url != null) {
                    links.put(cover, url);
                }
            }
        }
        return links;
    }
}
